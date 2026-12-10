package dev.flowforge.workspaces.application;

import dev.flowforge.audit.AuditAction;
import dev.flowforge.audit.WorkspaceAudit;
import dev.flowforge.workspaces.domain.WorkspaceRole;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class WorkspaceService {
    private static final String MEMBERSHIPS = """
        SELECT w.id, w.name, w.description, w.created_at, m.role
        FROM workspaces w JOIN workspace_members m ON m.workspace_id = w.id
        WHERE m.user_id = :actor
        """;
    private static final RowMapper<Workspace> WORKSPACE = (row, index) -> new Workspace(
        row.getObject("id", UUID.class), row.getString("name"), row.getString("description"),
        row.getObject("created_at", OffsetDateTime.class), WorkspaceRole.valueOf(row.getString("role")));
    private final JdbcClient database;
    private final WorkspaceAccess access;
    private final WorkspaceAudit audit;

    WorkspaceService(JdbcClient database, WorkspaceAccess access, WorkspaceAudit audit) {
        this.database = database;
        this.access = access;
        this.audit = audit;
    }

    @Transactional
    public Workspace create(UUID actor, String name, String description) {
        UUID id = UUID.randomUUID();
        database.sql("INSERT INTO workspaces (id, name, description) VALUES (:id, :name, :description)")
            .param("id", id).param("name", name.strip()).param("description", description).update();
        database.sql("INSERT INTO workspace_members (workspace_id, user_id, role) VALUES (:id, :actor, 'OWNER')")
            .param("id", id).param("actor", actor).update();
        audit.record(id, actor, AuditAction.WORKSPACE_CREATED, id);
        return get(actor, id);
    }

    public List<Workspace> list(UUID actor, int page, int size) {
        return database.sql(MEMBERSHIPS + " ORDER BY w.created_at DESC, w.id LIMIT :size OFFSET :offset")
            .param("actor", actor).param("size", size).param("offset", (long) page * size)
            .query(WORKSPACE).list();
    }

    public Workspace get(UUID actor, UUID id) {
        return database.sql(MEMBERSHIPS + " AND w.id = :id").param("actor", actor).param("id", id)
            .query(WORKSPACE).optional().orElseThrow(WorkspaceService::missingWorkspace);
    }

    @Transactional
    public Workspace update(UUID actor, UUID id, String name, String description) {
        access.lock(id);
        int changed = database.sql("""
            UPDATE workspaces w SET name = :name, description = :description
            WHERE w.id = :id AND EXISTS (
                SELECT 1 FROM workspace_members m WHERE m.workspace_id = w.id
                AND m.user_id = :actor AND m.role IN ('OWNER', 'ADMIN')
            )
            """).param("name", name.strip()).param("description", description)
            .param("id", id).param("actor", actor).update();
        if (changed == 0) {
            throw missingWorkspace();
        }
        audit.record(id, actor, AuditAction.WORKSPACE_UPDATED, id);
        return get(actor, id);
    }

    @Transactional
    public void delete(UUID actor, UUID id) {
        int changed = database.sql("""
            DELETE FROM workspaces w WHERE w.id = :id AND EXISTS (
                SELECT 1 FROM workspace_members m WHERE m.workspace_id = w.id
                AND m.user_id = :actor AND m.role = 'OWNER'
            )
            """).param("id", id).param("actor", actor).update();
        if (changed == 0) {
            throw missingWorkspace();
        }
    }

    private static ResponseStatusException missingWorkspace() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "Workspace unavailable");
    }

    public record Workspace(UUID id, String name, String description, OffsetDateTime createdAt, WorkspaceRole role) {}
}
