package dev.flowforge.workspaces.application;

import dev.flowforge.audit.AuditAction;
import dev.flowforge.audit.WorkspaceAudit;
import dev.flowforge.security.OpaqueTokens;
import dev.flowforge.workspaces.domain.WorkspaceRole;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class WorkspaceInvitationService {
    private static final RowMapper<Invitation> INVITATION = (row, index) -> new Invitation(
        row.getObject("id", UUID.class), row.getString("email"), WorkspaceRole.valueOf(row.getString("role")),
        row.getObject("expires_at", OffsetDateTime.class));
    private final JdbcClient database;
    private final WorkspaceAccess access;
    private final WorkspaceAudit audit;

    WorkspaceInvitationService(JdbcClient database, WorkspaceAccess access, WorkspaceAudit audit) {
        this.database = database;
        this.access = access;
        this.audit = audit;
    }

    @Transactional
    public IssuedInvitation create(UUID workspace, UUID actor, String email, WorkspaceRole role) {
        requireManagerWithLock(workspace, actor, role);
        String normalizedEmail = email.strip().toLowerCase(Locale.ROOT);
        boolean memberExists = database.sql("""
            SELECT EXISTS (
                SELECT 1 FROM workspace_members m JOIN users u ON u.id = m.user_id
                WHERE m.workspace_id = :workspace AND u.email = :email
            )
            """).param("workspace", workspace).param("email", normalizedEmail).query(Boolean.class).single();
        if (memberExists) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Account already belongs to the workspace");
        }

        String token = OpaqueTokens.generate();
        Invitation invitation = database.sql("""
            INSERT INTO workspace_invitations (id, workspace_id, invited_by, email, role, token_hash, expires_at)
            VALUES (:id, :workspace, :actor, :email, :role, :hash, statement_timestamp() + interval '7 days')
            ON CONFLICT (workspace_id, email) DO UPDATE SET
                id = EXCLUDED.id, invited_by = EXCLUDED.invited_by, role = EXCLUDED.role,
                token_hash = EXCLUDED.token_hash, created_at = EXCLUDED.created_at, expires_at = EXCLUDED.expires_at
            WHERE workspace_invitations.expires_at <= statement_timestamp()
            RETURNING id, email, role, expires_at
            """).param("id", UUID.randomUUID()).param("workspace", workspace).param("actor", actor)
            .param("email", normalizedEmail).param("role", role.name()).param("hash", OpaqueTokens.hash(token))
            .query(INVITATION).optional().orElseThrow(() ->
                new ResponseStatusException(HttpStatus.CONFLICT, "An active invitation already exists"));
        audit.record(workspace, actor, AuditAction.INVITATION_CREATED, invitation.id());
        return new IssuedInvitation(invitation, token);
    }

    @Transactional(readOnly = true)
    public List<Invitation> list(UUID workspace, UUID actor, int page, int size) {
        access.requireManager(workspace, actor);
        return database.sql("""
            SELECT i.id, i.email, i.role, i.expires_at
            FROM workspace_invitations i
            JOIN workspace_members manager ON manager.workspace_id = i.workspace_id AND manager.user_id = :actor
            WHERE i.workspace_id = :workspace AND i.expires_at > statement_timestamp()
              AND (manager.role = 'OWNER' OR (manager.role = 'ADMIN' AND i.role IN ('EDITOR', 'VIEWER')))
            ORDER BY i.created_at DESC, i.id LIMIT :size OFFSET :offset
            """).param("workspace", workspace).param("actor", actor).param("size", size)
            .param("offset", (long) page * size).query(INVITATION).list();
    }

    @Transactional
    public void revoke(UUID workspace, UUID actor, UUID invitationId) {
        access.requireManager(workspace, actor);
        access.lock(workspace);
        WorkspaceRole manager = access.requireManager(workspace, actor);
        int removed = database.sql("""
            DELETE FROM workspace_invitations WHERE workspace_id = :workspace AND id = :id
              AND (:isOwner OR role IN ('EDITOR', 'VIEWER'))
            """).param("workspace", workspace).param("id", invitationId)
            .param("isOwner", manager == WorkspaceRole.OWNER).update();
        if (removed == 0) {
            throw unavailable();
        }
        audit.record(workspace, actor, AuditAction.INVITATION_REVOKED, invitationId);
    }

    @Transactional
    public void accept(UUID workspace, UUID actor, String token) {
        String tokenHash = OpaqueTokens.hash(token);
        findEligible(workspace, actor, tokenHash);
        access.lock(workspace);
        Invitation invitation = findEligible(workspace, actor, tokenHash);
        database.sql("""
            INSERT INTO workspace_members (workspace_id, user_id, role) VALUES (:workspace, :actor, :role)
            ON CONFLICT (workspace_id, user_id) DO NOTHING
            """).param("workspace", workspace).param("actor", actor).param("role", invitation.role().name()).update();
        database.sql("DELETE FROM workspace_invitations WHERE id = :id")
            .param("id", invitation.id()).update();
        audit.record(workspace, actor, AuditAction.INVITATION_ACCEPTED, invitation.id());
    }

    private Invitation findEligible(UUID workspace, UUID actor, String tokenHash) {
        return database.sql("""
            SELECT i.id, i.email, i.role, i.expires_at
            FROM workspace_invitations i
            JOIN users recipient ON recipient.id = :actor AND recipient.email = i.email
            JOIN workspace_members inviter ON inviter.workspace_id = i.workspace_id AND inviter.user_id = i.invited_by
            WHERE i.workspace_id = :workspace AND i.token_hash = :hash AND i.expires_at > statement_timestamp()
              AND (inviter.role = 'OWNER' OR (inviter.role = 'ADMIN' AND i.role IN ('EDITOR', 'VIEWER')))
            """).param("workspace", workspace).param("actor", actor).param("hash", tokenHash)
            .query(INVITATION).optional().orElseThrow(WorkspaceInvitationService::unavailable);
    }

    private void requireManagerWithLock(UUID workspace, UUID actor, WorkspaceRole role) {
        access.requireManager(workspace, actor);
        access.lock(workspace);
        if (!access.requireManager(workspace, actor).canManage(role)) {
            throw WorkspaceAccess.forbidden();
        }
    }

    private static ResponseStatusException unavailable() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "Invitation unavailable");
    }

    public record Invitation(UUID id, String email, WorkspaceRole role, OffsetDateTime expiresAt) {}
    public record IssuedInvitation(Invitation invitation, String token) {}
}
