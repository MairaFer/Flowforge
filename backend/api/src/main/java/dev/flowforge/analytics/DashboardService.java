package dev.flowforge.analytics;

import dev.flowforge.audit.WorkspaceAudit;
import dev.flowforge.workspaces.application.WorkspaceAccess;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class DashboardService {
    private static final String EXECUTIONS = """
        FROM workflow_executions e JOIN workflows w ON w.id = e.workflow_id
        WHERE w.workspace_id = :workspace AND e.requested_at >= :from AND e.requested_at < :to
        """;
    private final JdbcClient database;
    private final WorkspaceAccess access;
    private final WorkspaceAudit audit;

    DashboardService(JdbcClient database, WorkspaceAccess access, WorkspaceAudit audit) {
        this.database = database;
        this.access = access;
        this.audit = audit;
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Dashboard load(UUID workspace, UUID actor, OffsetDateTime from, OffsetDateTime to, String zoneName) {
        var role = access.requireMember(workspace, actor);
        Duration duration = Duration.between(from, to);
        if (duration.isZero() || duration.isNegative() || duration.compareTo(Duration.ofDays(366)) > 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Dashboard period must be between zero and 366 days");
        }
        if (!zoneName.equals("UTC") && !ZoneId.getAvailableZoneIds().contains(zoneName)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Unknown dashboard time zone");
        }
        ZoneId zone = ZoneId.of(zoneName);
        boolean hourly = duration.compareTo(Duration.ofHours(48)) <= 0;
        String granularity = hourly ? "hour" : "day";
        WorkflowCounts workflows = database.sql("""
            SELECT count(*) AS total, count(*) FILTER (WHERE EXISTS (
                SELECT 1 FROM workflow_versions v WHERE v.workflow_id = w.id
            )) AS published, count(*) FILTER (WHERE w.state = 'ACTIVE') AS active,
            count(*) FILTER (WHERE w.state = 'INACTIVE') AS inactive,
            count(*) FILTER (WHERE w.state = 'ARCHIVED') AS archived
            FROM workflows w WHERE w.workspace_id = :workspace
            """).param("workspace", workspace).query((row, index) -> new WorkflowCounts(
                row.getLong("total"), row.getLong("published"), row.getLong("active"), row.getLong("inactive"),
                row.getLong("archived"))).single();
        ExecutionCounts counts = inRange(database.sql("""
            SELECT count(*) AS total, count(*) FILTER (WHERE e.status = 'SUCCESS') AS succeeded,
                count(*) FILTER (WHERE e.status = 'FAILED') AS failed,
                count(*) FILTER (WHERE e.status = 'CANCELLED') AS cancelled,
                count(*) FILTER (WHERE e.status = 'QUEUED') AS active,
                CAST(round(avg(extract(epoch FROM (e.finished_at - e.started_at)) * 1000)
                    FILTER (WHERE e.status IN ('SUCCESS', 'FAILED'))) AS bigint) AS avg_ms
            """ + EXECUTIONS), workspace, from, to).query((row, index) -> new ExecutionCounts(
                row.getLong("total"), row.getLong("succeeded"), row.getLong("failed"), row.getLong("cancelled"),
                row.getLong("active"), row.getObject("avg_ms", Long.class))).single();
        long completed = counts.succeeded() + counts.failed();
        Rates rates = new Rates(completed == 0 ? null : (double) counts.succeeded() / completed,
            completed == 0 ? null : (double) counts.failed() / completed);

        ZoneId bucketZone = hourly ? ZoneOffset.UTC : zone;
        List<Bucket> actual = inRange(database.sql("""
            SELECT date_trunc(:unit, e.requested_at, :zone) AS bucket,
                count(*) FILTER (WHERE e.status = 'SUCCESS') AS succeeded,
                count(*) FILTER (WHERE e.status = 'FAILED') AS failed,
                count(*) FILTER (WHERE e.status = 'CANCELLED') AS cancelled,
                count(*) FILTER (WHERE e.status = 'QUEUED') AS active
            """ + EXECUTIONS + " GROUP BY bucket ORDER BY bucket"), workspace, from, to)
            .param("unit", granularity).param("zone", hourly ? "UTC" : zoneName).query((row, index) -> new Bucket(
                row.getObject("bucket", OffsetDateTime.class), row.getLong("succeeded"), row.getLong("failed"),
                row.getLong("cancelled"), row.getLong("active"))).list();

        List<Recent> recent = inRange(database.sql("""
            SELECT e.id, e.workflow_id, w.name, e.version, e.requested_at,
                CASE WHEN e.status = 'QUEUED' AND EXISTS (
                    SELECT 1 FROM execution_controls c WHERE c.execution_id = e.id AND c.attempt > 0
                ) THEN 'RUNNING' ELSE e.status END AS status
            """ + EXECUTIONS + " ORDER BY e.requested_at DESC, e.id LIMIT 10"), workspace, from, to)
            .query((row, index) -> new Recent(row.getObject("id", UUID.class), row.getObject("workflow_id", UUID.class),
                row.getString("name"), row.getInt("version"), row.getString("status"),
                row.getObject("requested_at", OffsetDateTime.class))).list();
        List<TopWorkflow> top = inRange(database.sql("SELECT w.id, w.name, count(*) AS executions " + EXECUTIONS
            + " GROUP BY w.id, w.name ORDER BY executions DESC, w.id LIMIT 5"), workspace, from, to)
            .query((row, index) -> new TopWorkflow(row.getObject("id", UUID.class), row.getString("name"),
                row.getLong("executions"))).list();
        List<Upcoming> upcoming = database.sql("""
            SELECT s.id, s.workflow_id, w.name, s.version, s.next_run_at, s.time_zone
            FROM schedules s JOIN workflows w ON w.id = s.workflow_id
            WHERE w.workspace_id = :workspace AND s.enabled AND w.state = 'ACTIVE'
            ORDER BY s.next_run_at, s.id LIMIT 5
            """).param("workspace", workspace).query((row, index) -> new Upcoming(
                row.getObject("id", UUID.class), row.getObject("workflow_id", UUID.class), row.getString("name"),
                row.getInt("version"), row.getObject("next_run_at", OffsetDateTime.class), row.getString("time_zone"))).list();
        List<WorkspaceAudit.Event> activity = role.managesMembers() ? audit.list(workspace, actor, null, null, 5).events() : List.of();
        return new Dashboard(workflows, counts, rates, granularity, fillBuckets(from, to, bucketZone, hourly, actual),
            recent, top, upcoming, activity, role.managesMembers());
    }

    private JdbcClient.StatementSpec inRange(JdbcClient.StatementSpec statement, UUID workspace, OffsetDateTime from,
                                              OffsetDateTime to) {
        return statement.param("workspace", workspace).param("from", from).param("to", to);
    }

    private static List<Bucket> fillBuckets(OffsetDateTime from, OffsetDateTime to, ZoneId zone, boolean hourly,
                                             List<Bucket> observed) {
        Map<Instant, Bucket> values = new HashMap<>();
        observed.forEach(bucket -> values.put(bucket.time().toInstant(), bucket));
        ZonedDateTime local = from.atZoneSameInstant(zone);
        ZonedDateTime current = hourly ? local.truncatedTo(ChronoUnit.HOURS) : local.toLocalDate().atStartOfDay(zone);
        List<Bucket> series = new ArrayList<>();
        while (current.toInstant().isBefore(to.toInstant())) {
            OffsetDateTime boundary = current.toOffsetDateTime();
            series.add(values.getOrDefault(boundary.toInstant(), new Bucket(boundary, 0, 0, 0, 0)));
            current = hourly ? current.plusHours(1) : current.toLocalDate().plusDays(1).atStartOfDay(zone);
        }
        return series;
    }

    public record Dashboard(WorkflowCounts workflows, ExecutionCounts executions, Rates rates, String granularity,
                            List<Bucket> series, List<Recent> recent, List<TopWorkflow> topWorkflows,
                            List<Upcoming> upcoming, List<WorkspaceAudit.Event> activity, boolean canReadAudit) {}
    public record WorkflowCounts(long total, long published, long active, long inactive, long archived) {}
    public record ExecutionCounts(long total, long succeeded, long failed, long cancelled, long active,
                                  Long averageDurationMs) {}
    public record Rates(Double success, Double failure) {}
    public record Bucket(OffsetDateTime time, long succeeded, long failed, long cancelled, long active) {}
    public record Recent(UUID id, UUID workflowId, String workflowName, int version, String status,
                         OffsetDateTime requestedAt) {}
    public record TopWorkflow(UUID workflowId, String name, long executions) {}
    public record Upcoming(UUID scheduleId, UUID workflowId, String workflowName, int version,
                           OffsetDateTime nextRunAt, String timeZone) {}
}
