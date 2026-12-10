package dev.flowforge.workflows.application;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.flowforge.audit.AuditAction;
import dev.flowforge.audit.WorkspaceAudit;
import dev.flowforge.security.OpaqueTokens;
import dev.flowforge.workspaces.application.WorkspaceAccess;
import dev.flowforge.workspaces.domain.WorkspaceRole;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class WebhookService {
    private static final String COLUMNS = """
        h.id, h.workflow_id, h.version, h.trigger_id, h.method, h.response_status, h.signing_required, h.enabled
        """;
    private static final String SCOPED = "SELECT " + COLUMNS + """
        FROM webhook_endpoints h JOIN workflows w ON w.id = h.workflow_id
        JOIN workspace_members m ON m.workspace_id = w.workspace_id
        WHERE w.workspace_id = :workspace AND m.user_id = :actor
        """;
    private static final RowMapper<Endpoint> ENDPOINT = (row, index) -> new Endpoint(row.getObject("id", UUID.class),
        row.getObject("workflow_id", UUID.class), row.getInt("version"), row.getString("trigger_id"),
        Method.valueOf(row.getString("method")), row.getInt("response_status"), row.getBoolean("signing_required"),
        row.getBoolean("enabled"));
    private final JdbcClient database;
    private final WorkspaceAccess access;
    private final WorkflowService workflows;
    private final ObjectMapper json;
    private final WorkspaceAudit audit;

    WebhookService(JdbcClient database, WorkspaceAccess access, WorkflowService workflows, ObjectMapper json,
                   WorkspaceAudit audit) {
        this.database = database;
        this.access = access;
        this.workflows = workflows;
        this.json = json;
        this.audit = audit;
    }

    public List<Endpoint> list(UUID workspace, UUID actor, UUID workflow, int page, int size) {
        access.requireMember(workspace, actor);
        return scoped(workspace, actor, """
            AND (CAST(:workflow AS uuid) IS NULL OR h.workflow_id = :workflow)
            ORDER BY h.created_at DESC, h.id LIMIT :size OFFSET :offset
            """).param("workflow", workflow).param("size", size).param("offset", (long) page * size)
            .query(ENDPOINT).list();
    }

    @Transactional
    public Issued create(UUID workspace, UUID actor, Draft draft) {
        authorizeWrite(workspace, actor);
        validate(workspace, actor, draft);
        UUID id = UUID.randomUUID();
        String token = OpaqueTokens.generate();
        bind(database.sql("""
            INSERT INTO webhook_endpoints(id, workflow_id, version, trigger_id, method, response_status,
                signing_required, enabled, token_hash)
            VALUES (:id, :workflow, :version, :trigger, :method, :status, :sign, :enabled, :hash)
            """).param("id", id).param("hash", OpaqueTokens.hash(token)), draft).update();
        audit.record(workspace, actor, AuditAction.WEBHOOK_CREATED, id);
        return new Issued(get(workspace, actor, id), token);
    }

    @Transactional
    public Endpoint update(UUID workspace, UUID actor, UUID id, Draft draft) {
        authorizeWrite(workspace, actor);
        Endpoint endpoint = get(workspace, actor, id);
        validate(workspace, actor, draft);
        if (!endpoint.workflowId().equals(draft.workflowId())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "An existing webhook belongs to one workflow");
        }
        bind(database.sql("""
            UPDATE webhook_endpoints SET version = :version, trigger_id = :trigger,
                method = :method, response_status = :status, signing_required = :sign, enabled = :enabled
            WHERE id = :id
            """).param("id", id), draft).update();
        audit.record(workspace, actor, AuditAction.WEBHOOK_UPDATED, id);
        return get(workspace, actor, id);
    }

    @Transactional
    public Issued rotate(UUID workspace, UUID actor, UUID id) {
        authorizeWrite(workspace, actor);
        Endpoint endpoint = get(workspace, actor, id);
        String token = OpaqueTokens.generate();
        database.sql("UPDATE webhook_endpoints SET token_hash = :hash WHERE id = :id")
            .param("id", id).param("hash", OpaqueTokens.hash(token)).update();
        audit.record(workspace, actor, AuditAction.WEBHOOK_ROTATED, id);
        return new Issued(endpoint, token);
    }

    @Transactional
    public void delete(UUID workspace, UUID actor, UUID id) {
        authorizeWrite(workspace, actor);
        get(workspace, actor, id);
        database.sql("DELETE FROM webhook_endpoints WHERE id = :id").param("id", id).update();
        audit.record(workspace, actor, AuditAction.WEBHOOK_DELETED, id);
    }

    public List<Call> calls(UUID workspace, UUID actor, UUID id, int page, int size) {
        get(workspace, actor, id);
        return database.sql("""
            SELECT c.execution_id, c.received_at
            FROM webhook_calls c JOIN webhook_endpoints h ON h.id = c.webhook_id
            JOIN workflows w ON w.id = h.workflow_id JOIN workspace_members m ON m.workspace_id = w.workspace_id
            WHERE h.id = :id AND w.workspace_id = :workspace AND m.user_id = :actor
            ORDER BY c.received_at DESC, c.id DESC LIMIT :size OFFSET :offset
            """).param("id", id).param("workspace", workspace).param("actor", actor).param("size", size)
            .param("offset", (long) page * size).query((row, index) ->
                new Call(row.getObject("execution_id", UUID.class), row.getObject("received_at", OffsetDateTime.class))).list();
    }

    @Transactional
    public Received receive(UUID id, String method, String token, String timestamp, String signature, byte[] rawBody) {
        if (token == null || !token.matches("[A-Za-z0-9_-]{43}")) {
            throw WebhookSignature.unauthorized();
        }
        String hash = OpaqueTokens.hash(token);
        authenticate(load(id, false), hash);
        SecretEndpoint locked = load(id, true);
        authenticate(locked, hash);
        Endpoint endpoint = locked.endpoint();
        if (!endpoint.method().name().equals(method)) {
            throw new ResponseStatusException(HttpStatus.METHOD_NOT_ALLOWED, "Webhook method is not enabled");
        }
        String verified = endpoint.signingRequired() ? WebhookSignature.verify(token, timestamp, signature, rawBody,
            Instant.now()) : null;
        if (verified != null && database.sql("""
            SELECT EXISTS (SELECT 1 FROM webhook_calls WHERE webhook_id = :id AND signature = :signature)
            """).param("id", id).param("signature", verified).query(Boolean.class).single()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Webhook signature has already been used");
        }
        if (database.sql("""
            SELECT count(*) >= 60 FROM (
                SELECT 1 FROM webhook_calls WHERE webhook_id = :id AND received_at > clock_timestamp() - interval '1 minute'
                LIMIT 60
            ) recent
            """).param("id", id).query(Boolean.class).single()) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "Webhook rate limit exceeded");
        }
        UUID execution = workflows.enqueueWebhook(endpoint.workflowId(), endpoint.version(), endpoint.triggerId(),
            id, parseBody(rawBody), method);
        database.sql("""
            INSERT INTO webhook_calls(webhook_id, execution_id, signature) VALUES (:id, :execution, :signature)
            """).param("id", id).param("execution", execution).param("signature", verified).update();
        return new Received(execution, endpoint.responseStatus());
    }

    @Scheduled(initialDelay = 60_000, fixedDelay = 60_000)
    void purgeOldCalls() {
        database.sql("""
            DELETE FROM webhook_calls WHERE id IN (
                SELECT id FROM webhook_calls WHERE received_at < clock_timestamp() - interval '7 days'
                ORDER BY received_at LIMIT 1000
            )
            """).update();
    }

    private JsonNode parseBody(byte[] body) {
        try {
            JsonNode parsed = json.reader().with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                .readTree(new ByteArrayInputStream(body));
            if (parsed != null && parsed.isObject()) {
                return parsed;
            }
        } catch (IOException exception) {
            throw invalidPayload();
        }
        throw invalidPayload();
    }

    private static ResponseStatusException invalidPayload() {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, "A single JSON object is required");
    }

    private SecretEndpoint load(UUID id, boolean lock) {
        return database.sql("SELECT " + COLUMNS + ", h.token_hash FROM webhook_endpoints h WHERE h.id = :id"
            + (lock ? " FOR UPDATE" : "")).param("id", id)
            .query((row, index) -> new SecretEndpoint(ENDPOINT.mapRow(row, index), row.getString("token_hash")))
            .optional().orElseThrow(WebhookService::unavailable);
    }

    private static void authenticate(SecretEndpoint secret, String suppliedHash) {
        if (!MessageDigest.isEqual(secret.tokenHash().getBytes(StandardCharsets.UTF_8),
            suppliedHash.getBytes(StandardCharsets.UTF_8))) {
            throw WebhookSignature.unauthorized();
        }
        if (!secret.endpoint().enabled()) {
            throw unavailable();
        }
    }

    private Endpoint get(UUID workspace, UUID actor, UUID id) {
        return scoped(workspace, actor, " AND h.id = :id").param("id", id).query(ENDPOINT).optional()
            .orElseThrow(WebhookService::unavailable);
    }

    private JdbcClient.StatementSpec scoped(UUID workspace, UUID actor, String suffix) {
        return database.sql(SCOPED + suffix).param("workspace", workspace).param("actor", actor);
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

    private void validate(UUID workspace, UUID actor, Draft draft) {
        if (!workflows.get(draft.workflowId(), actor).workspaceId().equals(workspace)) {
            throw unavailable();
        }
        var version = workflows.version(draft.workflowId(), actor, draft.version());
        if (version.definition().nodes().stream()
            .noneMatch(node -> node.id().equals(draft.triggerId()) && node.type().equals("webhook"))) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Select a webhook trigger from the published version");
        }
        if (draft.responseStatus() != 200 && draft.responseStatus() != 202 && draft.responseStatus() != 204) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Webhook response status must be 200, 202, or 204");
        }
    }

    private static JdbcClient.StatementSpec bind(JdbcClient.StatementSpec statement, Draft draft) {
        return statement.param("workflow", draft.workflowId()).param("version", draft.version())
            .param("trigger", draft.triggerId()).param("method", draft.method().name())
            .param("status", draft.responseStatus()).param("sign", draft.signingRequired()).param("enabled", draft.enabled());
    }

    private static ResponseStatusException unavailable() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "Webhook unavailable");
    }

    public enum Method { POST, PUT, PATCH }
    public record Draft(UUID workflowId, int version, String triggerId, Method method, int responseStatus,
                        boolean signingRequired, boolean enabled) {}
    public record Endpoint(UUID id, UUID workflowId, int version, String triggerId, Method method, int responseStatus,
                           boolean signingRequired, boolean enabled) {}
    public record Issued(Endpoint endpoint, String token) {}
    public record Call(UUID executionId, OffsetDateTime receivedAt) {}
    public record Received(UUID executionId, int status) {}
    private record SecretEndpoint(Endpoint endpoint, String tokenHash) {}
}
