package dev.flowforge.credentials;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.flowforge.audit.AuditAction;
import dev.flowforge.audit.WorkspaceAudit;
import dev.flowforge.credentials.CredentialCipher.Encrypted;
import dev.flowforge.workspaces.application.WorkspaceAccess;
import java.time.OffsetDateTime;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class CredentialService {
    private static final String FIELDS = "id, name, kind, key_id, created_at, updated_at";
    private static final RowMapper<Metadata> METADATA = (row, index) -> new Metadata(
        row.getObject("id", UUID.class), row.getString("name"), CredentialKind.valueOf(row.getString("kind")),
        row.getString("key_id"), row.getObject("created_at", OffsetDateTime.class),
        row.getObject("updated_at", OffsetDateTime.class));
    private final JdbcClient database;
    private final WorkspaceAccess access;
    private final CredentialCipher cipher;
    private final ObjectMapper json;
    private final WorkspaceAudit audit;

    CredentialService(JdbcClient database, WorkspaceAccess access, CredentialCipher cipher, ObjectMapper json,
                      WorkspaceAudit audit) {
        this.database = database;
        this.access = access;
        this.cipher = cipher;
        this.json = json;
        this.audit = audit;
    }

    public List<Metadata> list(UUID workspace, UUID actor, int page, int size) {
        authorize(workspace, actor, false);
        return database.sql("""
            SELECT c.id, c.name, c.kind, c.key_id, c.created_at, c.updated_at
            FROM credentials c JOIN workspace_members m ON m.workspace_id = c.workspace_id
            WHERE c.workspace_id = :workspace AND m.user_id = :actor AND m.role IN ('OWNER', 'ADMIN')
            ORDER BY c.created_at DESC, c.id LIMIT :size OFFSET :offset
            """).param("workspace", workspace).param("actor", actor).param("size", size)
            .param("offset", (long) page * size).query(METADATA).list();
    }

    @Transactional
    public Metadata create(UUID workspace, UUID actor, String name, CredentialKind kind, Map<String, String> value) {
        authorize(workspace, actor, true);
        UUID id = UUID.randomUUID();
        Encrypted encrypted = encrypt(workspace, id, kind, value);
        try {
            database.sql("""
                INSERT INTO credentials(id, workspace_id, name, kind, key_id, nonce, ciphertext)
                VALUES (:id, :workspace, :name, :kind, :key, :nonce, :ciphertext)
                """).param("id", id).param("workspace", workspace).param("name", name.strip())
                .param("kind", kind.name()).param("key", encrypted.keyId()).param("nonce", encrypted.nonce())
                .param("ciphertext", encrypted.ciphertext()).update();
        } catch (DuplicateKeyException exception) {
            throw duplicate();
        }
        audit.record(workspace, actor, AuditAction.CREDENTIAL_CREATED, id);
        return metadata(workspace, id);
    }

    @Transactional
    public Metadata update(UUID workspace, UUID actor, UUID id, String name, Map<String, String> value) {
        authorize(workspace, actor, true);
        Metadata current = metadata(workspace, id);
        try {
            if (value == null) {
                database.sql("""
                    UPDATE credentials SET name = :name, updated_at = clock_timestamp()
                    WHERE workspace_id = :workspace AND id = :id
                    """).param("name", name.strip()).param("workspace", workspace).param("id", id).update();
            } else {
                replace(workspace, id, name.strip(), encrypt(workspace, id, current.kind(), value));
            }
        } catch (DuplicateKeyException exception) {
            throw duplicate();
        }
        audit.record(workspace, actor, value == null ? AuditAction.CREDENTIAL_RENAMED : AuditAction.CREDENTIAL_REPLACED, id);
        return metadata(workspace, id);
    }

    @Transactional
    public Metadata rekey(UUID workspace, UUID actor, UUID id) {
        authorize(workspace, actor, true);
        Metadata current = metadata(workspace, id);
        if (current.keyId().equals(cipher.activeKey())) {
            return current;
        }
        Encrypted existing = database.sql("""
            SELECT key_id, nonce, ciphertext FROM credentials WHERE workspace_id = :workspace AND id = :id
            """).param("workspace", workspace).param("id", id).query((row, index) ->
                new Encrypted(row.getString("key_id"), row.getBytes("nonce"), row.getBytes("ciphertext"))).single();
        byte[] clear = cipher.decrypt(workspace, id, current.kind().name(), existing);
        try {
            replace(workspace, id, current.name(), cipher.encrypt(workspace, id, current.kind().name(), clear));
        } finally {
            Arrays.fill(clear, (byte) 0);
        }
        audit.record(workspace, actor, AuditAction.CREDENTIAL_REKEYED, id);
        return metadata(workspace, id);
    }

    @Transactional
    public void delete(UUID workspace, UUID actor, UUID id) {
        authorize(workspace, actor, true);
        int deleted = database.sql("DELETE FROM credentials WHERE workspace_id = :workspace AND id = :id")
            .param("workspace", workspace).param("id", id).update();
        if (deleted == 0) {
            throw unavailable();
        }
        audit.record(workspace, actor, AuditAction.CREDENTIAL_DELETED, id);
    }

    private void replace(UUID workspace, UUID id, String name, Encrypted encrypted) {
        database.sql("""
            UPDATE credentials SET name = :name, key_id = :key, nonce = :nonce, ciphertext = :ciphertext,
                updated_at = clock_timestamp() WHERE workspace_id = :workspace AND id = :id
            """).param("name", name).param("key", encrypted.keyId()).param("nonce", encrypted.nonce())
            .param("ciphertext", encrypted.ciphertext()).param("workspace", workspace).param("id", id).update();
    }

    private Metadata metadata(UUID workspace, UUID id) {
        return database.sql("SELECT " + FIELDS + " FROM credentials WHERE workspace_id = :workspace AND id = :id")
            .param("workspace", workspace).param("id", id).query(METADATA).optional()
            .orElseThrow(CredentialService::unavailable);
    }

    private Encrypted encrypt(UUID workspace, UUID id, CredentialKind kind, Map<String, String> value) {
        kind.validate(value);
        try {
            byte[] clear = json.writeValueAsBytes(value);
            try {
                return cipher.encrypt(workspace, id, kind.name(), clear);
            } finally {
                Arrays.fill(clear, (byte) 0);
            }
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("Credential serialization failed", exception);
        }
    }

    private void authorize(UUID workspace, UUID actor, boolean lock) {
        requireManager(workspace, actor);
        if (lock) {
            access.lock(workspace);
            requireManager(workspace, actor);
        }
    }

    private void requireManager(UUID workspace, UUID actor) {
        if (!access.requireMember(workspace, actor).managesMembers()) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Insufficient credential permissions");
        }
    }

    private static ResponseStatusException unavailable() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "Credential unavailable");
    }

    private static ResponseStatusException duplicate() {
        return new ResponseStatusException(HttpStatus.CONFLICT, "Credential name is already in use");
    }

    public record Metadata(UUID id, String name, CredentialKind kind, String keyId, OffsetDateTime createdAt,
                           OffsetDateTime updatedAt) {}
}
