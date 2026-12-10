package dev.flowforge.workflows.application;

import dev.flowforge.audit.AuditAction;
import dev.flowforge.audit.WorkspaceAudit;
import dev.flowforge.workspaces.application.WorkspaceAccess;
import dev.flowforge.workspaces.domain.WorkspaceRole;
import java.sql.Types;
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
public class ScheduleService {
    private static final String COLUMNS = """
        s.id, s.workflow_id, s.version, s.trigger_id, s.mode, s.interval_minutes, s.cron, s.time_zone,
        s.enabled, s.next_run_at, s.last_execution_id
        """;
    private static final String SCOPED = "SELECT " + COLUMNS + """
        FROM schedules s JOIN workflows w ON w.id = s.workflow_id
        JOIN workspace_members m ON m.workspace_id = w.workspace_id
        WHERE w.workspace_id = :workspace AND m.user_id = :actor
        """;
    private static final RowMapper<Schedule> MAPPER = (row, index) -> new Schedule(row.getObject("id", UUID.class),
        row.getObject("workflow_id", UUID.class), row.getInt("version"), row.getString("trigger_id"),
        Mode.valueOf(row.getString("mode")), row.getObject("interval_minutes", Integer.class),
        row.getString("cron"), row.getString("time_zone"), row.getBoolean("enabled"),
        row.getObject("next_run_at", OffsetDateTime.class), row.getObject("last_execution_id", UUID.class));
    private final JdbcClient database;
    private final WorkspaceAccess access;
    private final WorkflowService workflows;
    private final WorkspaceAudit audit;

    ScheduleService(JdbcClient database, WorkspaceAccess access, WorkflowService workflows, WorkspaceAudit audit) {
        this.database = database;
        this.access = access;
        this.workflows = workflows;
        this.audit = audit;
    }

    public List<Schedule> list(UUID workspace, UUID actor, UUID workflow, int page, int size) {
        access.requireMember(workspace, actor);
        return scoped(workspace, actor, """
            AND (CAST(:workflow AS uuid) IS NULL OR s.workflow_id = :workflow)
            ORDER BY s.next_run_at NULLS LAST, s.id LIMIT :size OFFSET :offset
            """).param("workflow", workflow).param("size", size).param("offset", (long) page * size)
            .query(MAPPER).list();
    }

    @Transactional
    public Schedule create(UUID workspace, UUID actor, Draft draft) {
        authorizeWrite(workspace, actor);
        ScheduleRule rule = validate(workspace, actor, draft);
        OffsetDateTime next = rule.nextAfter(databaseNow());
        UUID id = UUID.randomUUID();
        bind(database.sql("""
            INSERT INTO schedules(id, workflow_id, version, trigger_id, mode, interval_minutes,
                cron, time_zone, enabled, next_run_at)
            VALUES (:id, :workflow, :version, :trigger, :mode, :minutes, :cron, :zone, :enabled, :next)
            """).param("id", id), draft, rule, next).update();
        audit.record(workspace, actor, AuditAction.SCHEDULE_CREATED, id);
        return get(workspace, actor, id);
    }

    @Transactional
    public Schedule update(UUID workspace, UUID actor, UUID id, Draft draft) {
        authorizeWrite(workspace, actor);
        get(workspace, actor, id);
        ScheduleRule rule = validate(workspace, actor, draft);
        OffsetDateTime next = rule.nextAfter(databaseNow());
        bind(database.sql("""
            UPDATE schedules SET workflow_id = :workflow, version = :version, trigger_id = :trigger,
                mode = :mode, interval_minutes = :minutes, cron = :cron, time_zone = :zone,
                enabled = :enabled, next_run_at = :next, updated_at = clock_timestamp(),
                last_execution_id = CASE WHEN workflow_id = :workflow THEN last_execution_id END
            WHERE id = :id
            """).param("id", id), draft, rule, next).update();
        audit.record(workspace, actor, AuditAction.SCHEDULE_UPDATED, id);
        return get(workspace, actor, id);
    }

    @Transactional
    public void delete(UUID workspace, UUID actor, UUID id) {
        authorizeWrite(workspace, actor);
        get(workspace, actor, id);
        database.sql("DELETE FROM schedules WHERE id = :id").param("id", id).update();
        audit.record(workspace, actor, AuditAction.SCHEDULE_DELETED, id);
    }

    @Transactional
    public boolean dispatchDue() {
        var candidate = database.sql("SELECT " + COLUMNS + """
            FROM schedules s JOIN workflows w ON w.id = s.workflow_id
            WHERE s.enabled AND w.state = 'ACTIVE' AND s.next_run_at <= clock_timestamp()
            ORDER BY s.next_run_at, s.id LIMIT 1 FOR UPDATE OF s SKIP LOCKED
            """).query(MAPPER).optional();
        if (candidate.isEmpty()) {
            return false;
        }
        Schedule schedule = candidate.orElseThrow();
        ScheduleRule rule = ScheduleRule.parse(schedule.mode(), schedule.intervalMinutes(), schedule.cron(),
            schedule.timeZone());
        OffsetDateTime currentTime = databaseNow();
        OffsetDateTime next = rule.nextAfter(currentTime.isAfter(schedule.nextRunAt()) ? currentTime : schedule.nextRunAt());
        var execution = workflows.enqueueScheduled(schedule.workflowId(), schedule.version(), schedule.triggerId(),
            schedule.id(), schedule.nextRunAt(), schedule.timeZone());
        if (execution.isEmpty()) {
            return false;
        }
        database.sql("""
            UPDATE schedules SET next_run_at = :next, last_execution_id = :execution WHERE id = :id
            """).param("next", next).param("execution", execution.orElseThrow()).param("id", schedule.id()).update();
        return true;
    }

    public Schedule get(UUID workspace, UUID actor, UUID id) {
        return scoped(workspace, actor, " AND s.id = :id").param("id", id).query(MAPPER).optional()
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Schedule unavailable"));
    }

    private JdbcClient.StatementSpec scoped(UUID workspace, UUID actor, String suffix) {
        return database.sql(SCOPED + suffix).param("workspace", workspace).param("actor", actor);
    }

    private ScheduleRule validate(UUID workspace, UUID actor, Draft draft) {
        if (!workflows.get(draft.workflowId(), actor).workspaceId().equals(workspace)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Workflow unavailable in this workspace");
        }
        var version = workflows.version(draft.workflowId(), actor, draft.version());
        if (version.definition().nodes().stream()
            .noneMatch(node -> node.id().equals(draft.triggerId()) && node.type().equals("schedule"))) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Select a schedule trigger from the published version");
        }
        return ScheduleRule.parse(draft.mode(), draft.intervalMinutes(), draft.cron(), draft.timeZone());
    }

    private JdbcClient.StatementSpec bind(JdbcClient.StatementSpec statement, Draft draft, ScheduleRule rule,
                                          OffsetDateTime next) {
        return statement.param("workflow", draft.workflowId()).param("version", draft.version())
            .param("trigger", draft.triggerId()).param("mode", rule.mode().name())
            .param("minutes", rule.intervalMinutes(), Types.INTEGER).param("cron", rule.cron(), Types.VARCHAR)
            .param("zone", rule.zone().getId()).param("enabled", draft.enabled())
            .param("next", draft.enabled() ? next : null, Types.TIMESTAMP_WITH_TIMEZONE);
    }

    private void authorizeWrite(UUID workspace, UUID actor) {
        requireEditor(workspace, actor);
        access.lock(workspace);
        requireEditor(workspace, actor);
    }

    private void requireEditor(UUID workspace, UUID actor) {
        if (access.requireMember(workspace, actor) == WorkspaceRole.VIEWER) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Insufficient workspace permissions");
        }
    }

    private OffsetDateTime databaseNow() {
        return database.sql("SELECT clock_timestamp()").query(OffsetDateTime.class).single();
    }

    public enum Mode { INTERVAL, CRON }

    public record Draft(UUID workflowId, int version, String triggerId, Mode mode, Integer intervalMinutes, String cron,
                        String timeZone, boolean enabled) {}

    public record Schedule(UUID id, UUID workflowId, int version, String triggerId, Mode mode, Integer intervalMinutes,
                           String cron, String timeZone, boolean enabled, OffsetDateTime nextRunAt, UUID lastExecutionId) {}
}
