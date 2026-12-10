package dev.flowforge.workspaces.application;

import dev.flowforge.workspaces.domain.WorkspaceRole;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

@Component
public class WorkspaceAccess {
    private final JdbcClient database;

    WorkspaceAccess(JdbcClient database) {
        this.database = database;
    }

    // Call from a transaction before reading roles for a workspace mutation.
    public void lock(UUID workspaceId) {
        database.sql("SELECT id FROM workspaces WHERE id = :id FOR UPDATE")
            .param("id", workspaceId).query(UUID.class).optional().orElseThrow(WorkspaceAccess::unavailable);
    }

    public WorkspaceRole requireMember(UUID workspaceId, UUID userId) {
        return database.sql("SELECT role FROM workspace_members WHERE workspace_id = :workspace AND user_id = :user")
            .param("workspace", workspaceId).param("user", userId)
            .query((row, index) -> WorkspaceRole.valueOf(row.getString("role")))
            .optional().orElseThrow(WorkspaceAccess::unavailable);
    }

    WorkspaceRole requireManager(UUID workspaceId, UUID userId) {
        WorkspaceRole role = requireMember(workspaceId, userId);
        if (!role.managesMembers()) {
            throw forbidden();
        }
        return role;
    }

    static ResponseStatusException unavailable() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "Workspace or membership unavailable");
    }

    static ResponseStatusException forbidden() {
        return new ResponseStatusException(HttpStatus.FORBIDDEN, "Insufficient workspace permissions");
    }
}
