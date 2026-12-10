package dev.flowforge.audit;

import dev.flowforge.workspaces.application.WorkspaceAccess;
import dev.flowforge.workspaces.domain.WorkspaceRole;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class WorkspaceAudit {
    private final JdbcClient database;
    private final WorkspaceAccess access;

    WorkspaceAudit(JdbcClient database, WorkspaceAccess access) {
        this.database = database;
        this.access = access;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void record(UUID workspace, UUID actor, AuditAction action, UUID resource) {
        persist(workspace, actor, action, resource, null, null, null);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void recordRoleChange(UUID workspace, UUID actor, UUID resource, WorkspaceRole previous, WorkspaceRole next) {
        persist(workspace, actor, AuditAction.MEMBER_ROLE_CHANGED, resource, previous.name(), next.name(), null);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void recordVersion(UUID workspace, UUID actor, AuditAction action, UUID resource, int version) {
        persist(workspace, actor, action, resource, null, null, version);
    }

    private void persist(UUID workspace, UUID actor, AuditAction action, UUID resource,
                         String previousRole, String newRole, Integer version) {
        database.sql("""
            INSERT INTO audit_logs(workspace_id, actor_id, resource_id, action, details)
            VALUES (:workspace, :actor, :resource, :action, jsonb_strip_nulls(jsonb_build_object(
                'previousRole', CAST(:previous AS text), 'newRole', CAST(:next AS text), 'version', CAST(:version AS integer))))
            """).param("workspace", workspace).param("actor", actor).param("resource", resource)
            .param("action", action.code()).param("previous", previousRole).param("next", newRole)
            .param("version", version).update();
    }

    public Page list(UUID workspace, UUID actor, Long before, String category, int size) {
        if (!access.requireMember(workspace, actor).managesMembers()) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Insufficient audit permissions");
        }
        List<Event> rows = database.sql("""
            SELECT a.id, a.actor_id, u.display_name, a.action, a.resource_id, a.created_at,
                a.details ->> 'previousRole' AS previous_role, a.details ->> 'newRole' AS new_role,
                CAST(a.details ->> 'version' AS integer) AS version
            FROM audit_logs a JOIN workspace_members m ON m.workspace_id = a.workspace_id AND m.user_id = :actor
            LEFT JOIN users u ON u.id = a.actor_id
            WHERE a.workspace_id = :workspace AND m.role IN ('OWNER','ADMIN') AND a.id < :before
                AND (CAST(:category AS varchar) IS NULL OR a.action LIKE :categoryPrefix)
            ORDER BY a.id DESC LIMIT :limit
            """).param("workspace", workspace).param("actor", actor)
            .param("before", before == null ? Long.MAX_VALUE : before).param("category", category)
            .param("categoryPrefix", category == null ? null : category + ".%").param("limit", size + 1)
            .query((row, index) -> new Event(row.getString("id"), row.getObject("actor_id", UUID.class),
                row.getString("display_name"), row.getString("action"), row.getObject("resource_id", UUID.class),
                row.getObject("created_at", OffsetDateTime.class), new Details(row.getString("previous_role"),
                    row.getString("new_role"), row.getObject("version", Integer.class)))).list();
        if (rows.size() <= size) {
            return new Page(rows, null);
        }
        List<Event> page = List.copyOf(rows.subList(0, size));
        return new Page(page, page.getLast().id());
    }

    public record Event(String id, UUID actorId, String actorName, String action, UUID resourceId,
                        OffsetDateTime createdAt, Details details) {}
    public record Details(String previousRole, String newRole, Integer version) {}
    public record Page(List<Event> events, String nextBefore) {}
}
