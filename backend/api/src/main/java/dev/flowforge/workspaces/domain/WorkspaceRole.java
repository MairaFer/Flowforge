package dev.flowforge.workspaces.domain;

public enum WorkspaceRole {
    OWNER, ADMIN, EDITOR, VIEWER;

    public boolean managesMembers() {
        return this == OWNER || this == ADMIN;
    }

    public boolean canManage(WorkspaceRole role) {
        return switch (this) {
            case OWNER -> role != OWNER;
            case ADMIN -> role == EDITOR || role == VIEWER;
            case EDITOR, VIEWER -> false;
        };
    }
}
