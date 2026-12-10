package dev.flowforge.audit;

public enum AuditAction {
    WORKSPACE_CREATED("workspace.created"),
    WORKSPACE_UPDATED("workspace.updated"),
    MEMBER_ROLE_CHANGED("member.role_changed"),
    MEMBER_REMOVED("member.removed"),
    INVITATION_CREATED("invitation.created"),
    INVITATION_REVOKED("invitation.revoked"),
    INVITATION_ACCEPTED("invitation.accepted"),
    WORKFLOW_CREATED("workflow.created"),
    WORKFLOW_UPDATED("workflow.updated"),
    WORKFLOW_PUBLISHED("workflow.published"),
    WORKFLOW_RESTORED("workflow.restored"),
    WORKFLOW_DUPLICATED("workflow.duplicated"),
    WORKFLOW_ACTIVATED("workflow.activated"),
    WORKFLOW_DEACTIVATED("workflow.deactivated"),
    WORKFLOW_ARCHIVED("workflow.archived"),
    WORKFLOW_UNARCHIVED("workflow.unarchived"),
    EXECUTION_REQUESTED("execution.requested"),
    EXECUTION_REPLAYED("execution.replayed"),
    EXECUTION_CANCEL_REQUESTED("execution.cancel_requested"),
    SCHEDULE_CREATED("schedule.created"),
    SCHEDULE_UPDATED("schedule.updated"),
    SCHEDULE_DELETED("schedule.deleted"),
    WEBHOOK_CREATED("webhook.created"),
    WEBHOOK_UPDATED("webhook.updated"),
    WEBHOOK_ROTATED("webhook.rotated"),
    WEBHOOK_DELETED("webhook.deleted"),
    CREDENTIAL_CREATED("credential.created"),
    CREDENTIAL_RENAMED("credential.renamed"),
    CREDENTIAL_REPLACED("credential.replaced"),
    CREDENTIAL_REKEYED("credential.rekeyed"),
    CREDENTIAL_DELETED("credential.deleted");

    private final String code;

    AuditAction(String code) {
        this.code = code;
    }

    public String code() {
        return code;
    }
}
