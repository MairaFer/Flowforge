package dev.flowforge.workflows.application;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import dev.flowforge.audit.AuditAction;
import dev.flowforge.audit.WorkspaceAudit;
import dev.flowforge.engine.execution.ExecutorRegistry;
import dev.flowforge.engine.execution.LocalExecutors;
import dev.flowforge.engine.execution.WorkflowEngine;
import dev.flowforge.engine.graph.GraphValidation.Issue;
import dev.flowforge.workflows.domain.WorkflowDefinition;
import dev.flowforge.workspaces.application.WorkspaceAccess;
import dev.flowforge.workspaces.domain.WorkspaceRole;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class WorkflowService {
    private static final String MEMBER_WORKFLOW = """
        FROM workflows w JOIN workspace_members m ON m.workspace_id = w.workspace_id
        WHERE w.id = :id AND m.user_id = :actor
        """;
    private static final String WORKFLOW_FIELDS = """
        SELECT w.id, w.workspace_id, w.name, w.description, w.draft, w.draft_revision, w.updated_at, w.state, w.tags,
            EXISTS(SELECT 1 FROM workflow_versions v WHERE v.workflow_id = w.id) AS published
        """;
    private static final String VERSION_COLUMNS = "version, draft_revision, name, description, definition, published_at";
    private static final int JSON_LIMIT = 131_072;
    private final JdbcClient database;
    private final WorkspaceAccess access;
    private final ObjectMapper json;
    private final WorkspaceAudit audit;
    private final ExecutorRegistry registry = LocalExecutors.registry();
    private final WorkflowEngine engine = new WorkflowEngine(registry);

    WorkflowService(JdbcClient database, WorkspaceAccess access, ObjectMapper json, WorkspaceAudit audit) {
        this.database = database;
        this.access = access;
        this.json = json;
        this.audit = audit;
    }

    public List<WorkflowSummary> list(UUID workspace, UUID actor, int page, int size, String search, State state,
                                      String tag, boolean sortByName) {
        access.requireMember(workspace, actor);
        return database.sql("""
            SELECT w.id, w.name, w.description, w.draft_revision, w.updated_at, w.state, w.tags,
                EXISTS(SELECT 1 FROM workflow_versions v WHERE v.workflow_id = w.id) AS published
            FROM workflows w JOIN workspace_members m ON m.workspace_id = w.workspace_id
            WHERE w.workspace_id = :workspace AND m.user_id = :actor
                AND (CAST(:state AS varchar) IS NULL OR w.state = :state)
                AND (strpos(lower(w.name), lower(:search)) > 0 OR strpos(lower(w.description), lower(:search)) > 0)
                AND (:tag = '' OR w.tags @> jsonb_build_array(CAST(:tag AS text)))
            ORDER BY CASE WHEN :sortByName THEN lower(w.name) END, w.updated_at DESC, w.id
            LIMIT :size OFFSET :offset
            """).param("workspace", workspace).param("actor", actor).param("size", size)
            .param("state", state == null ? null : state.name()).param("search", search.strip())
            .param("tag", tag.strip().toLowerCase(Locale.ROOT)).param("sortByName", sortByName)
            .param("offset", (long) page * size).query((row, index) -> new WorkflowSummary(
                row.getObject("id", UUID.class), row.getString("name"), row.getString("description"),
                row.getLong("draft_revision"), row.getObject("updated_at", OffsetDateTime.class),
                State.valueOf(row.getString("state")), row.getBoolean("published"), readTags(row.getString("tags")))).list();
    }

    @Transactional
    public Workflow create(UUID workspace, UUID actor, String name, String description) {
        return createDraft(workspace, actor, name, description, "{\"nodes\":[],\"edges\":[]}", List.of());
    }

    @Transactional
    public Workflow importDraft(UUID workspace, UUID actor, String name, String description,
                                WorkflowDefinition definition, List<String> tags) {
        return createDraft(workspace, actor, name, description, encodeLimited(definition), normalizeTags(tags));
    }

    private Workflow createDraft(UUID workspace, UUID actor, String name, String description, String draft,
                                 List<String> tags) {
        authorizeWorkspaceWrite(workspace, actor);
        UUID id = UUID.randomUUID();
        database.sql("""
            INSERT INTO workflows(id, workspace_id, name, description, draft, tags)
            VALUES (:id, :workspace, :name, :description, CAST(:draft AS jsonb), CAST(:tags AS jsonb))
            """).param("id", id).param("workspace", workspace).param("name", name.strip())
            .param("description", description).param("draft", draft).param("tags", encodeLimited(tags)).update();
        audit.record(workspace, actor, AuditAction.WORKFLOW_CREATED, id);
        return get(id, actor);
    }

    public Workflow get(UUID id, UUID actor) {
        return database.sql(WORKFLOW_FIELDS + MEMBER_WORKFLOW).param("actor", actor).param("id", id)
            .query((row, index) -> new Workflow(row.getObject("id", UUID.class),
                row.getObject("workspace_id", UUID.class), row.getString("name"), row.getString("description"),
                decode(row.getString("draft"), WorkflowDefinition.class), row.getLong("draft_revision"),
                row.getObject("updated_at", OffsetDateTime.class), State.valueOf(row.getString("state")),
                row.getBoolean("published"), readTags(row.getString("tags"))))
            .optional().orElseThrow(WorkflowService::unavailable);
    }

    private UUID workspaceOf(UUID workflowId, UUID actor) {
        return database.sql("SELECT w.workspace_id " + MEMBER_WORKFLOW)
            .param("id", workflowId).param("actor", actor).query(UUID.class)
            .optional().orElseThrow(WorkflowService::unavailable);
    }

    @Transactional
    public Workflow duplicate(UUID sourceId, UUID actor, String name) {
        UUID workspace = workspaceOf(sourceId, actor);
        authorizeWorkspaceWrite(workspace, actor);
        UUID id = UUID.randomUUID();
        int created = database.sql("""
            INSERT INTO workflows(id, workspace_id, name, description, draft, tags)
            SELECT :id, workspace_id, :name, description, draft, tags
            FROM workflows WHERE id = :source AND workspace_id = :workspace
            """).param("id", id).param("name", name.strip()).param("source", sourceId).param("workspace", workspace).update();
        if (created == 0) {
            throw unavailable();
        }
        audit.record(workspace, actor, AuditAction.WORKFLOW_DUPLICATED, id);
        return get(id, actor);
    }

    @Transactional
    public Workflow setTags(UUID id, UUID actor, List<String> tags) {
        UUID workspace = workspaceOf(id, actor);
        authorizeWorkspaceWrite(workspace, actor);
        Workflow current = get(id, actor);
        List<String> normalized = normalizeTags(tags);
        if (current.tags().equals(normalized)) {
            return current;
        }
        database.sql("UPDATE workflows SET tags = CAST(:tags AS jsonb), updated_at = clock_timestamp() WHERE id = :id")
            .param("tags", encodeLimited(normalized)).param("id", id).update();
        audit.record(workspace, actor, AuditAction.WORKFLOW_UPDATED, id);
        return get(id, actor);
    }

    private List<String> readTags(String tags) {
        return List.of(decode(tags, String[].class));
    }

    private static List<String> normalizeTags(List<String> tags) {
        List<String> normalized = tags.stream().map(tag -> tag.strip().toLowerCase(Locale.ROOT)).distinct().toList();
        if (normalized.stream().anyMatch(tag -> tag.isEmpty() || tag.length() > 32 || tag.contains(",")
            || tag.codePoints().anyMatch(Character::isISOControl))) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid workflow tag");
        }
        return normalized;
    }

    @Transactional
    public Workflow setState(UUID id, UUID actor, State state) {
        UUID workspace = workspaceOf(id, actor);
        authorizeWorkspaceWrite(workspace, actor);
        Workflow current = get(id, actor);
        if (current.state() == state) {
            return current;
        }
        if (state == State.ACTIVE && (current.state() == State.ARCHIVED || !current.published())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Restore and publish the workflow before activating it");
        }
        database.sql("UPDATE workflows SET state = :state, updated_at = clock_timestamp() WHERE id = :id")
            .param("state", state.name()).param("id", id).update();
        AuditAction action = switch (state) {
            case ACTIVE -> AuditAction.WORKFLOW_ACTIVATED;
            case INACTIVE -> current.state() == State.ARCHIVED ? AuditAction.WORKFLOW_UNARCHIVED : AuditAction.WORKFLOW_DEACTIVATED;
            case ARCHIVED -> AuditAction.WORKFLOW_ARCHIVED;
        };
        audit.record(workspace, actor, action, id);
        return get(id, actor);
    }

    @Transactional
    public Workflow save(UUID id, UUID actor, long expectedRevision, String name, String description,
                         WorkflowDefinition definition) {
        return writeDraft(id, actor, expectedRevision, name, description, definition, AuditAction.WORKFLOW_UPDATED);
    }

    private Workflow writeDraft(UUID id, UUID actor, long expectedRevision, String name, String description,
                                WorkflowDefinition definition, AuditAction action) {
        Workflow previous = lockWorkflow(id, actor, expectedRevision);
        database.sql("""
            UPDATE workflows SET name = :name, description = :description, draft = CAST(:draft AS jsonb),
                draft_revision = draft_revision + 1, updated_at = clock_timestamp()
            WHERE id = :id
            """).param("id", id).param("name", name.strip()).param("description", description)
            .param("draft", encodeLimited(definition)).update();
        audit.record(previous.workspaceId(), actor, action, id);
        return get(id, actor);
    }

    public Validation validate(UUID id, UUID actor, WorkflowDefinition definition) {
        Workflow workflow = get(id, actor);
        if (definition == null) {
            return validate(workflow.draft());
        }
        encodeLimited(definition);
        return validate(definition);
    }

    private Validation validate(WorkflowDefinition definition) {
        List<Issue> issues = registry.validate(definition.graph()).issues();
        return new Validation(issues.isEmpty(), issues);
    }

    @Transactional
    public Version publish(UUID id, UUID actor, long expectedRevision) {
        Workflow workflow = lockWorkflow(id, actor, expectedRevision);
        if (!validate(workflow.draft()).valid()) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "Workflow draft contains graph errors");
        }
        return database.sql("""
            INSERT INTO workflow_versions (workflow_id, version, draft_revision, name, description, definition)
            SELECT w.id, (SELECT COALESCE(MAX(version), 0) + 1 FROM workflow_versions WHERE workflow_id = w.id),
                w.draft_revision, w.name, w.description, w.draft
            FROM workflows w WHERE w.id = :id
            ON CONFLICT (workflow_id, draft_revision) DO NOTHING
            RETURNING
            """ + " " + VERSION_COLUMNS).param("id", id).query(versionMapper()).optional().map(created -> {
                if (created.version() == 1 && workflow.state() == State.INACTIVE) {
                    database.sql("UPDATE workflows SET state = 'ACTIVE' WHERE id = :id").param("id", id).update();
                }
                audit.recordVersion(workflow.workspaceId(), actor, AuditAction.WORKFLOW_PUBLISHED, id, created.version());
                return created;
            }).orElseGet(() ->
                database.sql("SELECT " + VERSION_COLUMNS + " FROM workflow_versions "
                    + "WHERE workflow_id = :id AND draft_revision = :revision")
                    .param("id", id).param("revision", expectedRevision).query(versionMapper()).single());
    }

    public List<VersionSummary> versions(UUID id, UUID actor, int page, int size) {
        workspaceOf(id, actor);
        return database.sql("""
            SELECT v.version, v.draft_revision, v.name, v.published_at
            FROM workflow_versions v JOIN workflows w ON w.id = v.workflow_id
            JOIN workspace_members m ON m.workspace_id = w.workspace_id
            WHERE v.workflow_id = :id AND m.user_id = :actor
            ORDER BY v.version DESC LIMIT :size OFFSET :offset
            """).param("id", id).param("actor", actor).param("size", size)
            .param("offset", (long) page * size).query((row, index) -> new VersionSummary(
                row.getInt("version"), row.getLong("draft_revision"), row.getString("name"),
                row.getObject("published_at", OffsetDateTime.class))).list();
    }

    public Version version(UUID id, UUID actor, int version) {
        return database.sql("""
            SELECT v.version, v.draft_revision, v.name, v.description, v.definition, v.published_at
            FROM workflow_versions v JOIN workflows w ON w.id = v.workflow_id
            JOIN workspace_members m ON m.workspace_id = w.workspace_id
            WHERE v.workflow_id = :id AND v.version = :version AND m.user_id = :actor
            """).param("id", id).param("version", version).param("actor", actor).query(versionMapper())
            .optional().orElseThrow(WorkflowService::unavailable);
    }

    @Transactional
    public Workflow restore(UUID id, UUID actor, int version, long expectedRevision) {
        Version snapshot = version(id, actor, version);
        return writeDraft(id, actor, expectedRevision, snapshot.name(), snapshot.description(), snapshot.definition(),
            AuditAction.WORKFLOW_RESTORED);
    }

    @Transactional
    public Execution execute(UUID id, UUID actor, int version, String trigger, JsonNode payload) {
        AuthorizedVersion authorized = authorizeExecution(id, actor, version, trigger);
        Version snapshot = authorized.version();
        JsonNode input = normalizePayload(payload);
        String replayInput = encodeLimited(input);
        UUID executionId = UUID.randomUUID();
        WorkflowEngine.Report report = engine.execute(new WorkflowEngine.Request(executionId, id, version,
            snapshot.definition().graph(), trigger, input, snapshot.definition().configurations()));
        database.sql("""
            INSERT INTO workflow_executions(id, workflow_id, version, status, trigger_id, started_at, report,
                requested_at, replay_payload, replay_expires_at)
            VALUES (:id, :workflow, :version, :status, :trigger, :started, CAST(:report AS jsonb),
                :started, CAST(:payload AS jsonb), :started + interval '7 days')
            """).param("id", executionId).param("workflow", id).param("version", version)
            .param("status", report.status().name()).param("trigger", trigger)
            .param("started", OffsetDateTime.ofInstant(report.startedAt(), ZoneOffset.UTC))
            .param("report", encode(report)).param("payload", replayInput).update();
        audit.record(authorized.workspaceId(), actor, AuditAction.EXECUTION_REQUESTED, executionId);
        return execution(id, actor, executionId);
    }

    @Transactional
    public Execution enqueue(UUID id, UUID actor, int version, String trigger, JsonNode payload) {
        AuthorizedVersion authorized = authorizeExecution(id, actor, version, trigger);
        UUID execution = persistQueued(id, version, trigger, encodeLimited(normalizePayload(payload)), null);
        audit.record(authorized.workspaceId(), actor, AuditAction.EXECUTION_REQUESTED, execution);
        return execution(id, actor, execution);
    }

    @Transactional
    public Execution replay(UUID id, UUID actor, UUID sourceId) {
        UUID workspace = workspaceOf(id, actor);
        authorizeWorkspaceWrite(workspace, actor);
        requireActive(id);
        ReplaySeed source = database.sql("""
            SELECT version, trigger_id, status,
                CASE WHEN replay_expires_at > clock_timestamp() THEN replay_payload END AS payload
            FROM workflow_executions WHERE workflow_id = :workflow AND id = :source
            """).param("workflow", id).param("source", sourceId).query((row, index) ->
                new ReplaySeed(row.getInt("version"), row.getString("trigger_id"),
                    row.getString("status"), row.getString("payload")))
            .optional().orElseThrow(WorkflowService::unavailable);
        if (source.status().equals("QUEUED")) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Execution has not finished");
        }
        if (source.payload() == null) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Original execution payload is unavailable");
        }
        UUID execution = persistQueued(id, source.version(), source.trigger(), source.payload(), sourceId);
        audit.record(workspace, actor, AuditAction.EXECUTION_REPLAYED, execution);
        return execution(id, actor, execution);
    }

    Optional<UUID> enqueueScheduled(UUID id, int version, String trigger, UUID scheduleId, OffsetDateTime scheduledAt,
                                    String timeZone) {
        if (!activeForExecution(id)) {
            return Optional.empty();
        }
        var payload = JsonNodeFactory.instance.objectNode().put("scheduleId", scheduleId.toString())
            .put("scheduledAt", scheduledAt.toInstant().toString()).put("timeZone", timeZone);
        return Optional.of(persistQueued(id, version, trigger, encodeLimited(payload), null));
    }

    UUID enqueueWebhook(UUID id, int version, String trigger, UUID webhookId, JsonNode body, String method) {
        requireActive(id);
        var payload = JsonNodeFactory.instance.objectNode().put("webhookId", webhookId.toString()).put("method", method);
        payload.set("body", body);
        return persistQueued(id, version, trigger, encodeLimited(payload), null);
    }

    private UUID persistQueued(UUID id, int version, String trigger, String input, UUID sourceId) {
        UUID executionId = UUID.randomUUID();
        database.sql("""
            INSERT INTO workflow_executions(id, workflow_id, version, status, trigger_id, started_at,
                finished_at, queued_payload, replay_payload, replay_expires_at, replayed_from)
            VALUES (:id, :workflow, :version, 'QUEUED', :trigger, clock_timestamp(), NULL, CAST(:payload AS jsonb),
                CAST(:payload AS jsonb), clock_timestamp() + interval '7 days', CAST(:source AS uuid))
            """).param("id", executionId).param("workflow", id).param("version", version)
            .param("trigger", trigger).param("payload", input).param("source", sourceId).update();
        database.sql("INSERT INTO outbox_events(execution_id) VALUES (:id)").param("id", executionId).update();
        database.sql("INSERT INTO execution_controls(execution_id) VALUES (:id)").param("id", executionId).update();
        return executionId;
    }

    private AuthorizedVersion authorizeExecution(UUID id, UUID actor, int version, String trigger) {
        UUID workspace = workspaceOf(id, actor);
        authorizeWorkspaceWrite(workspace, actor);
        requireActive(id);
        Version snapshot = version(id, actor, version);
        if (snapshot.definition().nodes().stream()
            .noneMatch(node -> node.id().equals(trigger) && node.type().equals("manual"))) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Select a manual trigger from the published version");
        }
        return new AuthorizedVersion(workspace, snapshot);
    }

    private boolean activeForExecution(UUID id) {
        return database.sql("SELECT state FROM workflows WHERE id = :id FOR SHARE")
            .param("id", id).query(String.class).optional().filter(State.ACTIVE.name()::equals).isPresent();
    }

    private void requireActive(UUID id) {
        if (!activeForExecution(id)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Workflow is not active");
        }
    }

    private static JsonNode normalizePayload(JsonNode payload) {
        return payload == null ? JsonNodeFactory.instance.objectNode() : payload;
    }

    public Execution execution(UUID id, UUID actor, UUID executionId) {
        return database.sql("""
            SELECT e.id, e.workflow_id, e.version,
                CASE WHEN e.status = 'QUEUED' AND c.attempt > 0 THEN 'RUNNING' ELSE e.status END AS status,
                e.trigger_id, e.started_at, e.finished_at, e.report, e.requested_at, e.replayed_from,
                (w.state = 'ACTIVE' AND e.status <> 'QUEUED' AND e.replay_payload IS NOT NULL
                    AND e.replay_expires_at > clock_timestamp()) AS can_replay
            FROM workflow_executions e JOIN workflows w ON w.id = e.workflow_id
            JOIN workspace_members m ON m.workspace_id = w.workspace_id
            LEFT JOIN execution_controls c ON c.execution_id = e.id
            WHERE e.workflow_id = :id AND e.id = :execution AND m.user_id = :actor
            """).param("id", id).param("execution", executionId).param("actor", actor).query((row, index) ->
                new Execution(row.getObject("id", UUID.class), row.getObject("workflow_id", UUID.class),
                    row.getInt("version"), row.getString("status"), row.getString("trigger_id"),
                    row.getObject("started_at", OffsetDateTime.class), row.getObject("finished_at", OffsetDateTime.class),
                    row.getString("report") == null ? null : decode(row.getString("report"), JsonNode.class),
                    row.getObject("requested_at", OffsetDateTime.class), row.getObject("replayed_from", UUID.class),
                    row.getBoolean("can_replay")))
            .optional().orElseThrow(WorkflowService::unavailable);
    }

    public List<ExecutionSummary> executions(UUID id, UUID actor, int page, int size) {
        workspaceOf(id, actor);
        return database.sql("""
            SELECT e.id, e.version,
                CASE WHEN e.status = 'QUEUED' AND c.attempt > 0 THEN 'RUNNING' ELSE e.status END AS status,
                e.trigger_id, e.started_at, e.finished_at, e.requested_at
            FROM workflow_executions e JOIN workflows w ON w.id = e.workflow_id
            JOIN workspace_members m ON m.workspace_id = w.workspace_id
            LEFT JOIN execution_controls c ON c.execution_id = e.id
            WHERE e.workflow_id = :id AND m.user_id = :actor
            ORDER BY e.requested_at DESC, e.id LIMIT :size OFFSET :offset
            """).param("id", id).param("actor", actor).param("size", size)
            .param("offset", (long) page * size).query((row, index) -> new ExecutionSummary(
                row.getObject("id", UUID.class), row.getInt("version"), row.getString("status"),
                row.getString("trigger_id"), row.getObject("started_at", OffsetDateTime.class),
                row.getObject("finished_at", OffsetDateTime.class), row.getObject("requested_at", OffsetDateTime.class))).list();
    }

    public Timeline timeline(UUID id, UUID actor, UUID executionId, Long before, int size) {
        boolean visible = database.sql("""
            SELECT EXISTS (
                SELECT 1 FROM workflow_executions e JOIN workflows w ON w.id = e.workflow_id
                JOIN workspace_members m ON m.workspace_id = w.workspace_id
                WHERE e.id = :execution AND e.workflow_id = :workflow AND m.user_id = :actor
            )
            """).param("execution", executionId).param("workflow", id).param("actor", actor)
            .query(Boolean.class).single();
        if (!visible) {
            throw unavailable();
        }
        List<TimelineEvent> rows = database.sql("""
            SELECT events.id, events.attempt, events.node_id, events.node_attempt, events.status,
                events.occurred_at, events.error_code, events.next_attempt_at
            FROM execution_events events JOIN workflow_executions e ON e.id = events.execution_id
            JOIN workflows w ON w.id = e.workflow_id JOIN workspace_members m ON m.workspace_id = w.workspace_id
            WHERE e.id = :execution AND e.workflow_id = :workflow AND m.user_id = :actor AND events.id < :before
            ORDER BY events.id DESC LIMIT :limit
            """).param("execution", executionId).param("workflow", id).param("actor", actor)
            .param("before", before == null ? Long.MAX_VALUE : before).param("limit", size + 1)
            .query((row, index) -> new TimelineEvent(row.getString("id"), row.getInt("attempt"),
                row.getString("node_id"), row.getInt("node_attempt"), row.getString("status"),
                row.getObject("occurred_at", OffsetDateTime.class), row.getString("error_code"),
                row.getObject("next_attempt_at", OffsetDateTime.class))).list();
        if (rows.size() <= size) {
            return new Timeline(rows, null);
        }
        List<TimelineEvent> page = List.copyOf(rows.subList(0, size));
        return new Timeline(page, page.getLast().id());
    }

    @Transactional
    public void cancel(UUID id, UUID actor, UUID executionId) {
        UUID workspace = workspaceOf(id, actor);
        authorizeWorkspaceWrite(workspace, actor);
        boolean alreadyRequested = database.sql("""
            SELECT c.cancel_requested FROM execution_controls c
            JOIN workflow_executions e ON e.id = c.execution_id
            WHERE e.id = :execution AND e.workflow_id = :workflow FOR UPDATE OF c
            """).param("execution", executionId).param("workflow", id).query(Boolean.class).optional()
            .orElseThrow(WorkflowService::unavailable);
        int accepted = database.sql("""
            UPDATE execution_controls c SET cancel_requested = true FROM workflow_executions e
            WHERE c.execution_id = :execution AND e.id = c.execution_id AND e.status = 'QUEUED'
            """).param("execution", executionId).update();
        if (accepted == 0) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Execution has already finished");
        }
        if (!alreadyRequested) {
            audit.record(workspace, actor, AuditAction.EXECUTION_CANCEL_REQUESTED, executionId);
        }
        database.sql("""
            UPDATE outbox_events SET available_at = LEAST(available_at, clock_timestamp())
            WHERE execution_id = :execution AND published_at IS NULL
            """).param("execution", executionId).update();
    }

    public Progress executionProgress(UUID id, UUID actor, UUID executionId) {
        var rows = database.sql("""
            SELECT COALESCE(c.attempt, 0) AS attempt, COALESCE(c.cancel_requested, false) AS cancelled,
                CASE WHEN e.status = 'QUEUED' AND c.attempt > 0 THEN 'RUNNING' ELSE e.status END AS execution_status,
                n.node_id, n.status, n.occurred_at, n.node_attempt, n.error_code, n.next_attempt_at
            FROM workflow_executions e JOIN workflows w ON w.id = e.workflow_id
            JOIN workspace_members m ON m.workspace_id = w.workspace_id
            LEFT JOIN execution_controls c ON c.execution_id = e.id
            LEFT JOIN LATERAL (
                SELECT DISTINCT ON (node_id) node_id, status, occurred_at, node_attempt, error_code, next_attempt_at
                FROM execution_events WHERE execution_id = e.id AND attempt = c.attempt
                ORDER BY node_id, id DESC
            ) n ON true
            WHERE e.workflow_id = :workflow AND e.id = :execution AND m.user_id = :actor
            ORDER BY n.occurred_at, n.node_id
            """).param("workflow", id).param("execution", executionId).param("actor", actor)
            .query((row, index) -> new ProgressRow(row.getString("execution_status"), row.getInt("attempt"),
                row.getBoolean("cancelled"),
                new NodeProgress(row.getString("node_id"), row.getString("status"),
                    row.getObject("occurred_at", OffsetDateTime.class), row.getInt("node_attempt"),
                    row.getString("error_code"), row.getObject("next_attempt_at", OffsetDateTime.class)))).list();
        if (rows.isEmpty()) {
            throw unavailable();
        }
        ProgressRow latest = rows.getFirst();
        return new Progress(latest.status(), latest.attempt(), latest.cancellationRequested(),
            rows.stream().map(ProgressRow::node).filter(node -> node.nodeId() != null).toList());
    }

    private Workflow lockWorkflow(UUID id, UUID actor, long expectedRevision) {
        authorizeWorkspaceWrite(workspaceOf(id, actor), actor);
        Workflow workflow = get(id, actor);
        if (workflow.state() == State.ARCHIVED) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Archived workflow is read-only");
        }
        if (workflow.draftRevision() != expectedRevision) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Workflow draft revision has changed");
        }
        return workflow;
    }

    private void authorizeWorkspaceWrite(UUID workspace, UUID actor) {
        requireEditor(workspace, actor);
        access.lock(workspace);
        requireEditor(workspace, actor);
    }

    private void requireEditor(UUID workspace, UUID actor) {
        if (access.requireMember(workspace, actor) == WorkspaceRole.VIEWER) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Insufficient workspace permissions");
        }
    }

    private RowMapper<Version> versionMapper() {
        return (row, index) -> new Version(row.getInt("version"), row.getLong("draft_revision"),
            row.getString("name"), row.getString("description"),
            decode(row.getString("definition"), WorkflowDefinition.class), row.getObject("published_at", OffsetDateTime.class));
    }

    private String encodeLimited(Object value) {
        byte[] bytes;
        try {
            bytes = json.writeValueAsBytes(value);
        } catch (JsonProcessingException exception) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid JSON document");
        }
        if (bytes.length > JSON_LIMIT) {
            throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, "JSON document exceeds 128 KiB");
        }
        return new String(bytes, java.nio.charset.StandardCharsets.UTF_8);
    }

    private String encode(Object value) {
        try {
            return json.writeValueAsString(value);
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("Cannot serialize execution report", exception);
        }
    }

    private <T> T decode(String value, Class<T> type) {
        try {
            return json.readValue(value, type);
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("Invalid persisted workflow data", exception);
        }
    }

    private static ResponseStatusException unavailable() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "Workflow resource unavailable");
    }

    public enum State { ACTIVE, INACTIVE, ARCHIVED }

    public record Workflow(UUID id, UUID workspaceId, String name, String description, WorkflowDefinition draft,
                           long draftRevision, OffsetDateTime updatedAt, State state, boolean published, List<String> tags) {}
    public record WorkflowSummary(UUID id, String name, String description, long draftRevision, OffsetDateTime updatedAt,
                                  State state, boolean published, List<String> tags) {}
    public record Validation(boolean valid, List<Issue> issues) {}
    public record Version(int version, long draftRevision, String name, String description, WorkflowDefinition definition,
                          OffsetDateTime publishedAt) {}
    public record VersionSummary(int version, long draftRevision, String name, OffsetDateTime publishedAt) {}
    public record Execution(UUID id, UUID workflowId, int version, String status, String triggerId,
                            OffsetDateTime startedAt, OffsetDateTime finishedAt, JsonNode report,
                            OffsetDateTime requestedAt, UUID replayedFrom, boolean canReplay) {}
    public record ExecutionSummary(UUID id, int version, String status, String triggerId,
                                   OffsetDateTime startedAt, OffsetDateTime finishedAt, OffsetDateTime requestedAt) {}
    public record Timeline(List<TimelineEvent> events, String nextBefore) {}
    public record TimelineEvent(String id, int executionAttempt, String nodeId, int nodeAttempt, String status,
                                OffsetDateTime occurredAt, String errorCode, OffsetDateTime nextAttemptAt) {}
    private record ReplaySeed(int version, String trigger, String status, String payload) {}
    private record AuthorizedVersion(UUID workspaceId, Version version) {}
    public record Progress(String status, int attempt, boolean cancellationRequested, List<NodeProgress> nodes) {
        public boolean terminal() {
            return switch (status) {
                case "SUCCESS", "FAILED", "CANCELLED" -> true;
                default -> false;
            };
        }
    }
    public record NodeProgress(String nodeId, String status, OffsetDateTime occurredAt, int nodeAttempt,
                               String errorCode, OffsetDateTime nextAttemptAt) {}
    private record ProgressRow(String status, int attempt, boolean cancellationRequested, NodeProgress node) {}
}
