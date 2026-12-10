package dev.flowforge.workspaces.application;

import dev.flowforge.audit.AuditAction;
import dev.flowforge.audit.WorkspaceAudit;
import dev.flowforge.workspaces.domain.WorkspaceRole;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class WorkspaceMemberService {
    private final JdbcClient database;
    private final WorkspaceAccess access;
    private final WorkspaceAudit audit;

    WorkspaceMemberService(JdbcClient database, WorkspaceAccess access, WorkspaceAudit audit) {
        this.database = database;
        this.access = access;
        this.audit = audit;
    }

    public List<Member> list(UUID workspace, UUID actor, int page, int size) {
        access.requireMember(workspace, actor);
        return database.sql("""
            SELECT u.id, u.display_name, m.role
            FROM workspace_members m JOIN users u ON u.id = m.user_id
            WHERE m.workspace_id = :workspace AND EXISTS (
                SELECT 1 FROM workspace_members WHERE workspace_id = :workspace AND user_id = :actor
            )
            ORDER BY u.display_name, u.id LIMIT :size OFFSET :offset
            """).param("workspace", workspace).param("actor", actor).param("size", size)
            .param("offset", (long) page * size).query((row, index) -> new Member(
                row.getObject("id", UUID.class), row.getString("display_name"),
                WorkspaceRole.valueOf(row.getString("role")))).list();
    }

    @Transactional
    public void update(UUID workspace, UUID actor, UUID member, WorkspaceRole role) {
        AllowedChange change = authorizeChange(workspace, actor, member);
        if (!change.manager().canManage(role)) {
            throw WorkspaceAccess.forbidden();
        }
        int changed = database.sql("""
            UPDATE workspace_members SET role = :role
            WHERE workspace_id = :workspace AND user_id = :member AND role <> :role
            """)
            .param("role", role.name()).param("workspace", workspace).param("member", member).update();
        if (!role.managesMembers()) {
            revokeIssuedInvitations(workspace, member);
        }
        if (changed > 0) {
            audit.recordRoleChange(workspace, actor, member, change.target(), role);
        }
    }

    @Transactional
    public void remove(UUID workspace, UUID actor, UUID member) {
        authorizeChange(workspace, actor, member);
        database.sql("DELETE FROM workspace_members WHERE workspace_id = :workspace AND user_id = :member")
            .param("workspace", workspace).param("member", member).update();
        revokeIssuedInvitations(workspace, member);
        audit.record(workspace, actor, AuditAction.MEMBER_REMOVED, member);
    }

    private void revokeIssuedInvitations(UUID workspace, UUID member) {
        database.sql("DELETE FROM workspace_invitations WHERE workspace_id = :workspace AND invited_by = :member")
            .param("workspace", workspace).param("member", member).update();
    }

    private AllowedChange authorizeChange(UUID workspace, UUID actor, UUID member) {
        access.requireManager(workspace, actor);
        access.lock(workspace);
        WorkspaceRole manager = access.requireManager(workspace, actor);
        WorkspaceRole target = access.requireMember(workspace, member);
        if (!manager.canManage(target)) {
            throw WorkspaceAccess.forbidden();
        }
        return new AllowedChange(manager, target);
    }

    public record Member(UUID id, String displayName, WorkspaceRole role) {}
    private record AllowedChange(WorkspaceRole manager, WorkspaceRole target) {}
}
