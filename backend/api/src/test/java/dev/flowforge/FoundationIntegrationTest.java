package dev.flowforge;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.flowforge.security.OpaqueTokens;
import dev.flowforge.workflows.application.ScheduleService;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.HexFormat;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mock.web.MockCookie;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.RequestBuilder;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = "flowforge.scheduling.enabled=false")
@AutoConfigureMockMvc
@Testcontainers
class FoundationIntegrationTest {
    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:17-alpine");

    @DynamicPropertySource
    static void configuration(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("flowforge.jwt-key", () -> "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=");
        registry.add("flowforge.credentials.keys", () -> "v1=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=");
    }

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcClient database;
    @Autowired ScheduleService schedules;
    @MockitoBean JavaMailSender mail;

    @Test
    void credentialValuesStayEncryptedAndAreScopedToWorkspaceManagers() throws Exception {
        String owner = bearer(register("vault-owner@example.org"));
        String viewer = bearer(register("vault-viewer@example.org"));
        String stranger = bearer(register("vault-stranger@example.org"));
        String workspace = mvc.perform(post("/api/v1/workspaces").header("Authorization", owner)
            .contentType("application/json").content("{\"name\":\"Vault\"}"))
            .andExpect(status().isCreated()).andReturn().getResponse().getHeader("Location");
        String workspaceId = workspace.substring(workspace.lastIndexOf('/') + 1);
        database.sql("""
            INSERT INTO workspace_members(workspace_id,user_id,role)
            VALUES (CAST(:workspace AS uuid), CAST(:viewer AS uuid), 'VIEWER')
            """).param("workspace", workspaceId).param("viewer", accountId(viewer)).update();
        String base = workspace + "/credentials";
        String secret = "test-value-never-returned";
        MvcResult created = mvc.perform(post(base).header("Authorization", owner).contentType("application/json")
            .content("{\"name\":\"Integration token\",\"kind\":\"BEARER\",\"value\":{\"token\":\"" + secret + "\"}}"))
            .andExpect(status().isCreated()).andExpect(jsonPath("$.value").doesNotExist()).andReturn();
        String id = json.readTree(created.getResponse().getContentAsString()).required("id").asText();
        assertThat(created.getResponse().getContentAsString()).doesNotContain(secret);
        assertThat(database.sql("""
            SELECT position(convert_to(:secret, 'UTF8') IN ciphertext) = 0 AND octet_length(nonce) = 12
            FROM credentials WHERE id = CAST(:id AS uuid)
            """).param("secret", secret).param("id", id).query(Boolean.class).single()).isTrue();
        mvc.perform(get(base).header("Authorization", viewer)).andExpect(status().isForbidden());
        mvc.perform(get(base).header("Authorization", stranger)).andExpect(status().isNotFound());
        mvc.perform(post(base + "/" + id + "/rekey").header("Authorization", viewer)).andExpect(status().isForbidden());
        mvc.perform(put(base + "/" + id).header("Authorization", owner).contentType("application/json")
            .content("{\"name\":\"Updated\",\"value\":{\"token\":\"another-test-secret\"}}"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.ciphertext").doesNotExist());
        mvc.perform(delete(base + "/" + id).header("Authorization", owner)).andExpect(status().isNoContent());
        assertThat(database.sql("""
            SELECT action FROM audit_logs WHERE resource_id = CAST(:id AS uuid) ORDER BY id
            """).param("id", id).query(String.class).list())
            .containsExactly("credential.created", "credential.replaced", "credential.deleted");
    }

    @Test
    void acceptsSignedWebhooksAndRejectsReplayAndRotatedTokens() throws Exception {
        String owner = bearer(register("webhook-owner@example.org"));
        String stranger = bearer(register("webhook-stranger@example.org"));
        String workspace = mvc.perform(post("/api/v1/workspaces").header("Authorization", owner)
            .contentType("application/json").content("{\"name\":\"Webhooks\"}"))
            .andExpect(status().isCreated()).andReturn().getResponse().getHeader("Location");
        String workflow = mvc.perform(post(workspace + "/workflows").header("Authorization", owner)
            .contentType("application/json").content("{\"name\":\"Webhook workflow\"}"))
            .andExpect(status().isCreated()).andReturn().getResponse().getHeader("Location");
        String workflowId = workflow.substring(workflow.lastIndexOf('/') + 1);
        mvc.perform(put(workflow + "/draft").header("Authorization", owner).contentType("application/json").content("""
            {"name":"Webhook","expectedRevision":1,"definition":{"nodes":[{"id":"hook","type":"webhook"}],"edges":[]}}
            """)).andExpect(status().isOk());
        mvc.perform(post(workflow + "/publish").header("Authorization", owner).contentType("application/json")
            .content("{\"expectedRevision\":2}")).andExpect(status().isOk());
        String management = workspace + "/webhooks";
        MvcResult created = mvc.perform(post(management).header("Authorization", owner).contentType("application/json")
            .content("""
                {"workflowId":"%s","version":1,"triggerId":"hook","method":"POST","responseStatus":202,
                 "signingRequired":true,"enabled":true}
                """.formatted(workflowId))).andExpect(status().isCreated()).andReturn();
        JsonNode issued = json.readTree(created.getResponse().getContentAsString());
        String id = issued.required("endpoint").required("id").asText();
        String token = issued.required("token").asText();
        String inbox = "/api/v1/webhook-inbox/" + id;
        String body = "{\"order\":42}";
        String timestamp = Long.toString(Instant.now().getEpochSecond());
        String signature = signWebhook(token, timestamp, body);
        mvc.perform(post(inbox).contentType("application/json").content(body))
            .andExpect(status().isUnauthorized());
        mvc.perform(signedWebhook(inbox, token, timestamp, signature, "{\"order\":43}"))
            .andExpect(status().isUnauthorized());
        MvcResult accepted = mvc.perform(signedWebhook(inbox, token, timestamp, signature, body))
            .andExpect(status().isAccepted()).andExpect(jsonPath("$.executionId").isNotEmpty()).andReturn();
        mvc.perform(signedWebhook(inbox, token, timestamp, signature, body))
            .andExpect(status().isConflict());
        mvc.perform(get(management + "/" + id + "/calls").header("Authorization", stranger))
            .andExpect(status().isNotFound());
        mvc.perform(get(management + "/" + id + "/calls").header("Authorization", owner))
            .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(1));
        String executionId = json.readTree(accepted.getResponse().getContentAsString()).required("executionId").asText();
        database.sql("""
            INSERT INTO webhook_calls(webhook_id, execution_id)
            SELECT CAST(:id AS uuid), CAST(:execution AS uuid) FROM generate_series(1, 59)
            """).param("id", id).param("execution", executionId).update();
        String nextBody = "{\"order\":44}";
        mvc.perform(signedWebhook(inbox, token, timestamp, signWebhook(token, timestamp, nextBody), nextBody))
            .andExpect(status().isTooManyRequests());
        mvc.perform(post(management + "/" + id + "/rotate").header("Authorization", owner))
            .andExpect(status().isOk()).andExpect(jsonPath("$.token").isNotEmpty());
        mvc.perform(signedWebhook(inbox, token, timestamp, signature, body)).andExpect(status().isUnauthorized());
        mvc.perform(post(inbox).contentType("application/json").content("x".repeat(64 * 1024 + 1)))
            .andExpect(status().isPayloadTooLarge());
    }

    private RequestBuilder signedWebhook(String path, String token, String timestamp, String signature, String body) {
        return post(path).contentType("application/json").content(body)
            .header("X-FlowForge-Webhook-Token", token).header("X-FlowForge-Timestamp", timestamp)
            .header("X-FlowForge-Signature", signature);
    }

    private static String signWebhook(String token, String timestamp, String body) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(token.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        return "sha256=" + HexFormat.of().formatHex(mac.doFinal((timestamp + "." + body).getBytes(StandardCharsets.UTF_8)));
    }

    @Test
    void dispatchesADueScheduleOnceAcrossConcurrentPollers() throws Exception {
        String owner = bearer(register("schedule-owner@example.org"));
        String stranger = bearer(register("schedule-stranger@example.org"));
        String workspace = mvc.perform(post("/api/v1/workspaces").header("Authorization", owner)
            .contentType("application/json").content("{\"name\":\"Scheduling\"}"))
            .andExpect(status().isCreated()).andReturn().getResponse().getHeader("Location");
        String workflow = mvc.perform(post(workspace + "/workflows").header("Authorization", owner)
            .contentType("application/json").content("{\"name\":\"Scheduled workflow\"}"))
            .andExpect(status().isCreated()).andReturn().getResponse().getHeader("Location");
        String workflowId = workflow.substring(workflow.lastIndexOf('/') + 1);
        mvc.perform(put(workflow + "/draft").header("Authorization", owner).contentType("application/json").content("""
            {"name":"Schedule","expectedRevision":1,"definition":{"nodes":[{"id":"clock","type":"schedule"}],"edges":[]}}
            """)).andExpect(status().isOk());
        mvc.perform(post(workflow + "/publish").header("Authorization", owner).contentType("application/json")
            .content("{\"expectedRevision\":2}")).andExpect(status().isOk());

        String body = """
            {"workflowId":"%s","version":1,"triggerId":"clock","mode":"INTERVAL","intervalMinutes":10,
             "timeZone":"America/Sao_Paulo","enabled":true}
            """.formatted(workflowId);
        mvc.perform(post(workspace + "/schedules").header("Authorization", stranger)
            .contentType("application/json").content(body)).andExpect(status().isNotFound());
        String schedule = mvc.perform(post(workspace + "/schedules").header("Authorization", owner)
            .contentType("application/json").content(body)).andExpect(status().isCreated())
            .andExpect(jsonPath("$.nextRunAt").isNotEmpty()).andReturn().getResponse().getHeader("Location");
        String id = schedule.substring(schedule.lastIndexOf('/') + 1);
        database.sql("UPDATE schedules SET next_run_at = now() - interval '1 hour' WHERE id = CAST(:id AS uuid)")
            .param("id", id).update();
        try (var pollers = Executors.newFixedThreadPool(2)) {
            var first = pollers.submit(schedules::dispatchDue);
            var second = pollers.submit(schedules::dispatchDue);
            assertThat(java.util.List.of(first.get(10, TimeUnit.SECONDS), second.get(10, TimeUnit.SECONDS)))
                .containsExactlyInAnyOrder(true, false);
        }
        mvc.perform(get(schedule).header("Authorization", owner)).andExpect(status().isOk())
            .andExpect(jsonPath("$.lastExecutionId").isNotEmpty());
        assertThat(database.sql("""
            SELECT count(*) FROM workflow_executions e JOIN outbox_events o ON o.execution_id = e.id
            WHERE e.workflow_id = CAST(:workflow AS uuid) AND e.queued_payload ->> 'scheduleId' = :schedule
            """).param("workflow", workflowId).param("schedule", id).query(Long.class).single()).isEqualTo(1);
        mvc.perform(put(schedule).header("Authorization", owner).contentType("application/json")
            .content(body.replace("true", "false"))).andExpect(status().isOk())
            .andExpect(jsonPath("$.enabled").value(false));
        assertThat(schedules.dispatchDue()).isFalse();
    }

    @Test
    void publishedWorkflowsAreImmutableAndExecutionsAreScopedToTheWorkspace() throws Exception {
        String owner = bearer(register("workflow-owner@example.org"));
        String stranger = bearer(register("workflow-stranger@example.org"));
        String workspace = mvc.perform(post("/api/v1/workspaces").header("Authorization", owner)
            .contentType("application/json").content("{\"name\":\"Workflow tests\"}"))
            .andExpect(status().isCreated()).andReturn().getResponse().getHeader("Location");
        String workflow = mvc.perform(post(workspace + "/workflows").header("Authorization", owner)
            .contentType("application/json").content("{\"name\":\"Orders\"}"))
            .andExpect(status().isCreated()).andReturn().getResponse().getHeader("Location");
        assertThat(workflow).isNotNull();

        mvc.perform(post(workflow + "/publish").header("Authorization", owner).contentType("application/json")
            .content("{\"expectedRevision\":1}")).andExpect(status().isUnprocessableEntity());
        String definition = """
            {"nodes":[{"id":"start","type":"manual","position":{"x":30,"y":45}},{"id":"order","type":"generate-json",
             "config":{"value":"{{trigger.body.order}}"}}],
             "edges":[{"source":"start","sourcePort":"out","target":"order","targetPort":"in"}],
             "groups":[{"id":"orders","name":"Order processing","members":["start","order"]}]}
            """;
        String draft = "{\"expectedRevision\":1,\"name\":\"Orders\",\"definition\":" + definition + "}";
        mvc.perform(put(workflow + "/draft").header("Authorization", owner).contentType("application/json").content(draft))
            .andExpect(status().isOk()).andExpect(jsonPath("$.draftRevision").value(2));
        mvc.perform(put(workflow + "/draft").header("Authorization", owner).contentType("application/json").content(draft))
            .andExpect(status().isConflict());
        mvc.perform(post(workflow + "/validate").header("Authorization", owner))
            .andExpect(status().isOk()).andExpect(jsonPath("$.valid").value(true));
        String unsaved = "{\"nodes\":[],\"edges\":[]}";
        mvc.perform(post(workflow + "/validate").header("Authorization", owner).contentType("application/json")
            .content(unsaved)).andExpect(status().isOk()).andExpect(jsonPath("$.issues[0].code").value("EMPTY_GRAPH"));
        mvc.perform(post(workflow + "/validate").header("Authorization", stranger).contentType("application/json")
            .content(unsaved)).andExpect(status().isNotFound());
        String invalidGrouping = definition.replace("\"members\":[\"start\",\"order\"]",
            "\"members\":[\"start\",\"missing\"]");
        mvc.perform(post(workflow + "/validate").header("Authorization", owner).contentType("application/json")
            .content(invalidGrouping)).andExpect(status().isBadRequest());
        mvc.perform(get(workflow).header("Authorization", owner)).andExpect(status().isOk())
            .andExpect(jsonPath("$.draftRevision").value(2)).andExpect(jsonPath("$.draft.nodes.length()").value(2));
        for (int retry = 0; retry < 2; retry++) {
            mvc.perform(post(workflow + "/publish").header("Authorization", owner).contentType("application/json")
                .content("{\"expectedRevision\":2}")).andExpect(status().isOk()).andExpect(jsonPath("$.version").value(1));
        }
        String audit = workspace + "/audit";
        mvc.perform(get(audit).header("Authorization", stranger)).andExpect(status().isNotFound());
        MvcResult latestAudit = mvc.perform(get(audit + "?category=workflow&size=1").header("Authorization", owner))
            .andExpect(status().isOk()).andExpect(jsonPath("$.events[0].action").value("workflow.published"))
            .andExpect(jsonPath("$.events[0].details.version").value(1)).andReturn();
        String auditCursor = json.readTree(latestAudit.getResponse().getContentAsString()).required("nextBefore").asText();
        mvc.perform(get(audit + "?category=workflow&before=" + auditCursor).header("Authorization", owner))
            .andExpect(status().isOk()).andExpect(jsonPath("$.events.length()").value(2))
            .andExpect(jsonPath("$.events[0].action").value("workflow.updated"))
            .andExpect(jsonPath("$.events[1].action").value("workflow.created"));
        mvc.perform(put(workflow + "/draft").header("Authorization", owner).contentType("application/json").content("""
            {"expectedRevision":2,"name":"Revised draft","definition":{"nodes":[],"edges":[]}}
            """)).andExpect(status().isOk());
        mvc.perform(get(workflow + "/versions/1").header("Authorization", owner))
            .andExpect(status().isOk()).andExpect(jsonPath("$.name").value("Orders"))
            .andExpect(jsonPath("$.definition.nodes[0].position.x").value(30.0))
            .andExpect(jsonPath("$.definition.groups[0].members[1]").value("order"));

        String run = """
            {"version":1,"triggerId":"start","payload":{"body":{"order":42}}}
            """;
        mvc.perform(post(workflow + "/execute").header("Authorization", stranger).contentType("application/json")
            .content(run)).andExpect(status().isNotFound());
        String execution = mvc.perform(post(workflow + "/execute").header("Authorization", owner)
            .contentType("application/json").content(run)).andExpect(status().isCreated())
            .andExpect(jsonPath("$.report.nodes.order.outputs.out").value(42))
            .andReturn().getResponse().getHeader("Location");
        mvc.perform(get(execution).header("Authorization", owner))
            .andExpect(status().isOk()).andExpect(jsonPath("$.version").value(1));
        mvc.perform(get(execution).header("Authorization", stranger)).andExpect(status().isNotFound());
        MvcResult eventResponse = mvc.perform(get(execution + "/events").header("Authorization", owner)
            .accept("text/event-stream")).andExpect(request().asyncStarted()).andReturn();
        mvc.perform(asyncDispatch(eventResponse)).andExpect(status().isOk())
            .andExpect(content().contentTypeCompatibleWith("text/event-stream"))
            .andExpect(content().string(org.hamcrest.Matchers.containsString("event:progress")))
            .andExpect(content().string(org.hamcrest.Matchers.containsString("\"status\":\"SUCCESS\"")));
        mvc.perform(get(execution + "/events").header("Authorization", stranger).accept("text/event-stream"))
            .andExpect(status().isNotFound());
        mvc.perform(get(workflow + "/executions").header("Authorization", owner))
            .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(1));
        String from = Instant.now().minusSeconds(3600).toString();
        String to = Instant.now().plusSeconds(60).toString();
        mvc.perform(get(workspace + "/analytics").header("Authorization", owner)
            .param("from", from).param("to", to).param("timeZone", "America/Sao_Paulo"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.workflows.total").value(1))
            .andExpect(jsonPath("$.workflows.published").value(1)).andExpect(jsonPath("$.executions.total").value(1))
            .andExpect(jsonPath("$.executions.succeeded").value(1)).andExpect(jsonPath("$.rates.success").value(1.0))
            .andExpect(jsonPath("$.recent[0].workflowId").value(workflow.substring(workflow.lastIndexOf('/') + 1)))
            .andExpect(jsonPath("$.canReadAudit").value(true));
        mvc.perform(get(workspace + "/analytics").header("Authorization", stranger).param("from", from).param("to", to))
            .andExpect(status().isNotFound());
        String sourceId = execution.substring(execution.lastIndexOf('/') + 1);
        database.sql("""
            INSERT INTO execution_events(execution_id, attempt, node_id, status, node_attempt)
            VALUES (CAST(:id AS uuid), 1, 'order', 'RUNNING', 1), (CAST(:id AS uuid), 1, 'order', 'SUCCESS', 1)
            """).param("id", sourceId).update();
        MvcResult firstPage = mvc.perform(get(execution + "/timeline?size=1").header("Authorization", owner))
            .andExpect(status().isOk()).andExpect(jsonPath("$.events[0].status").value("SUCCESS")).andReturn();
        String before = json.readTree(firstPage.getResponse().getContentAsString()).required("nextBefore").asText();
        mvc.perform(get(execution + "/timeline?size=1&before=" + before).header("Authorization", owner))
            .andExpect(status().isOk()).andExpect(jsonPath("$.events[0].status").value("RUNNING"));
        mvc.perform(get(execution + "/timeline").header("Authorization", stranger)).andExpect(status().isNotFound());
        mvc.perform(post(execution + "/retry").header("Authorization", stranger)).andExpect(status().isNotFound());
        MvcResult replayed = mvc.perform(post(execution + "/retry").header("Authorization", owner))
            .andExpect(status().isAccepted()).andExpect(jsonPath("$.version").value(1))
            .andExpect(jsonPath("$.status").value("QUEUED")).andExpect(jsonPath("$.replayedFrom").value(sourceId))
            .andReturn();
        String replayId = json.readTree(replayed.getResponse().getContentAsString()).required("id").asText();
        assertThat(replayId).isNotEqualTo(sourceId);
        assertThat(database.sql("""
            SELECT queued_payload #>> '{body,order}' FROM workflow_executions WHERE id = CAST(:id AS uuid)
            """).param("id", replayId).query(String.class).single()).isEqualTo("42");
        database.sql("""
            UPDATE workflow_executions SET replay_expires_at = now() - interval '1 day' WHERE id = CAST(:id AS uuid)
            """).param("id", sourceId).update();
        mvc.perform(post(execution + "/retry").header("Authorization", owner)).andExpect(status().isConflict());
        MvcResult queued = mvc.perform(post(workflow + "/execute/async").header("Authorization", owner)
            .contentType("application/json").content(run)).andExpect(status().isAccepted())
            .andExpect(jsonPath("$.status").value("QUEUED")).andReturn();
        String queuedId = json.readTree(queued.getResponse().getContentAsString()).required("id").asText();
        assertThat(database.sql("SELECT count(*) FROM outbox_events WHERE execution_id = CAST(:id AS uuid)")
            .param("id", queuedId).query(Long.class).single()).isEqualTo(1);
        mvc.perform(get(queued.getResponse().getHeader("Location")).header("Authorization", stranger))
            .andExpect(status().isNotFound());
        String queuedLocation = queued.getResponse().getHeader("Location");
        mvc.perform(post(queuedLocation + "/retry").header("Authorization", owner)).andExpect(status().isConflict());
        mvc.perform(post(queuedLocation + "/cancel").header("Authorization", stranger))
            .andExpect(status().isNotFound());
        mvc.perform(post(queuedLocation + "/cancel").header("Authorization", owner))
            .andExpect(status().isAccepted()).andExpect(jsonPath("$.cancellationRequested").value(true));
        mvc.perform(get(queuedLocation + "/progress").header("Authorization", owner))
            .andExpect(status().isOk()).andExpect(jsonPath("$.attempt").value(0))
            .andExpect(jsonPath("$.nodes.length()").value(0));
        mvc.perform(post(workflow + "/versions/1/restore").header("Authorization", owner).contentType("application/json")
            .content("{\"expectedRevision\":3}")).andExpect(status().isOk())
            .andExpect(jsonPath("$.draftRevision").value(4)).andExpect(jsonPath("$.draft.nodes.length()").value(2))
            .andExpect(jsonPath("$.draft.groups[0].id").value("orders"));
    }

    @Test
    void archivesPublishedWorkflowsAndDuplicatesOnlyTheDraft() throws Exception {
        String owner = bearer(register("lifecycle-owner@example.org"));
        String workspace = mvc.perform(post("/api/v1/workspaces").header("Authorization", owner)
            .contentType("application/json").content("{\"name\":\"Lifecycle\"}"))
            .andExpect(status().isCreated()).andReturn().getResponse().getHeader("Location");
        String workflow = mvc.perform(post(workspace + "/workflows").header("Authorization", owner)
            .contentType("application/json").content("{\"name\":\"Orders\"}"))
            .andExpect(status().isCreated()).andExpect(jsonPath("$.state").value("INACTIVE"))
            .andReturn().getResponse().getHeader("Location");
        mvc.perform(changeWorkflowState(workflow, owner, "ACTIVE")).andExpect(status().isConflict());
        mvc.perform(put(workflow + "/draft").header("Authorization", owner).contentType("application/json").content("""
            {"expectedRevision":1,"name":"Orders","definition":{"nodes":[{"id":"start","type":"manual"}],"edges":[]}}
            """)).andExpect(status().isOk());
        mvc.perform(post(workflow + "/publish").header("Authorization", owner).contentType("application/json")
            .content("{\"expectedRevision\":2}")).andExpect(status().isOk());
        mvc.perform(get(workflow).header("Authorization", owner)).andExpect(status().isOk())
            .andExpect(jsonPath("$.state").value("ACTIVE"));
        mvc.perform(changeWorkflowState(workflow, owner, "INACTIVE")).andExpect(status().isOk());
        mvc.perform(changeWorkflowState(workflow, owner, "ARCHIVED")).andExpect(status().isOk())
            .andExpect(jsonPath("$.published").value(true));
        mvc.perform(changeWorkflowState(workflow, owner, "ACTIVE")).andExpect(status().isConflict());
        mvc.perform(post(workflow + "/duplicate").header("Authorization", owner).contentType("application/json")
            .content("{\"name\":\"Orders copy\"}")).andExpect(status().isCreated())
            .andExpect(jsonPath("$.state").value("INACTIVE"))
            .andExpect(jsonPath("$.published").value(false))
            .andExpect(jsonPath("$.draftRevision").value(1))
            .andExpect(jsonPath("$.draft.nodes[0].id").value("start"));
        mvc.perform(changeWorkflowState(workflow, owner, "INACTIVE")).andExpect(status().isOk());
        mvc.perform(changeWorkflowState(workflow, owner, "ACTIVE")).andExpect(status().isOk());
    }

    private RequestBuilder changeWorkflowState(String workflow, String authorization, String state) {
        return put(workflow + "/state").header("Authorization", authorization).contentType("application/json")
            .content("{\"state\":\"" + state + "\"}");
    }

    @Test
    void workflowFilesRoundTripAsInactiveDraftsAndTagsFilterTheList() throws Exception {
        String owner = bearer(register("workflow-files@example.org"));
        String stranger = bearer(register("workflow-files-stranger@example.org"));
        String workspace = mvc.perform(post("/api/v1/workspaces").header("Authorization", owner)
            .contentType("application/json").content("{\"name\":\"Workflow files\"}"))
            .andExpect(status().isCreated()).andReturn().getResponse().getHeader("Location");
        String imports = workspace + "/workflows/import";
        String file = """
            {"formatVersion":1,"name":"Orders","description":"Sample","tags":[" Sales ","sales"],
             "definition":{"nodes":[{"id":"start","type":"manual"}],"edges":[]}}
            """;
        mvc.perform(post(imports).header("Authorization", stranger).contentType("application/json").content(file))
            .andExpect(status().isNotFound());
        String path = mvc.perform(post(imports).header("Authorization", owner).contentType("application/json").content(file))
            .andExpect(status().isCreated()).andExpect(jsonPath("$.state").value("INACTIVE"))
            .andExpect(jsonPath("$.tags.length()").value(1)).andReturn().getResponse().getHeader("Location");
        mvc.perform(put(path + "/tags").header("Authorization", owner).contentType("application/json")
            .content("{\"tags\":[\"Priority\"]}")).andExpect(status().isOk())
            .andExpect(jsonPath("$.draftRevision").value(1));
        mvc.perform(get(workspace + "/workflows?tag=PRIORITY&sort=NAME").header("Authorization", owner))
            .andExpect(status().isOk()).andExpect(jsonPath("$[0].tags[0]").value("priority"));
        mvc.perform(get(workspace + "/workflows?tag=sales").header("Authorization", owner))
            .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(0));
        mvc.perform(get(path + "/export").header("Authorization", stranger)).andExpect(status().isNotFound());
        String exported = mvc.perform(get(path + "/export").header("Authorization", owner))
            .andExpect(status().isOk()).andExpect(jsonPath("$.id").doesNotExist())
            .andReturn().getResponse().getContentAsString();
        mvc.perform(post(imports).header("Authorization", owner).contentType("application/json").content(exported))
            .andExpect(status().isCreated()).andExpect(jsonPath("$.published").value(false))
            .andExpect(jsonPath("$.tags[0]").value("priority"))
            .andExpect(jsonPath("$.draft.nodes[0].id").value("start"));
    }

    @Test
    void rejectsOversizedWorkflowRequestBodies() throws Exception {
        String owner = bearer(register("large-workflow@example.org"));
        String body = "{\"expectedRevision\":1,\"name\":\"" + "x".repeat(256 * 1024) + "\"}";
        mvc.perform(put("/api/v1/workflows/" + java.util.UUID.randomUUID() + "/draft")
            .header("Authorization", owner).contentType("application/json").content(body))
            .andExpect(status().isPayloadTooLarge());
    }

    @Test
    void recoveryDeliversASingleUseTokenAndRevokesExistingSessions() throws Exception {
        String email = "recover@example.org";
        MvcResult registration = register(email);
        mvc.perform(recoveryRequest("unknown-recovery@example.org"))
            .andExpect(status().isAccepted()).andExpect(content().string(""));
        mvc.perform(recoveryRequest(email)).andExpect(status().isAccepted()).andExpect(content().string(""));

        var message = ArgumentCaptor.forClass(SimpleMailMessage.class);
        verify(mail, timeout(3000)).send(message.capture());
        assertThat(message.getValue().getTo()).containsExactly(email);
        String text = message.getValue().getText().strip();
        String token = text.substring(text.lastIndexOf('\n') + 1).strip();
        String storedHash = database.sql("""
            SELECT r.token_hash FROM password_reset_tokens r JOIN users u ON u.id = r.user_id
            WHERE u.email = :email
            """).param("email", email).query(String.class).single();
        assertThat(storedHash).isEqualTo(OpaqueTokens.hash(token)).isNotEqualTo(token);

        String body = json.createObjectNode().put("token", token).put("newPassword", "new-recovery-password").toString();
        String confirm = "/api/v1/auth/password-reset/confirm";
        mvc.perform(post(confirm).contentType("application/json").content(body)).andExpect(status().isNoContent());
        mvc.perform(post(confirm).contentType("application/json").content(body)).andExpect(status().isBadRequest());
        mvc.perform(get("/api/v1/users/me").header("Authorization", bearer(registration)))
            .andExpect(status().isUnauthorized());
        mvc.perform(loginRequest(email, "integration-test-password")).andExpect(status().isUnauthorized());
        login(email, "new-recovery-password");
    }

    @Test
    void registrationRateLimitBlocksBeforeCreatingAnAccount() throws Exception {
        String address = "198.51.100.12";
        database.sql("""
            INSERT INTO auth_rate_limits(operation, scope, subject_hash, window_start, attempts)
            VALUES ('REGISTER', 'ADDRESS', :subject,
                date_bin(interval '15 minutes', statement_timestamp(), timestamptz '2000-01-01 00:00:00+00'), 60)
            """).param("subject", OpaqueTokens.hash(address)).update();

        mvc.perform(post("/api/v1/auth/register").with(request -> {
            request.setRemoteAddr(address);
            return request;
        }).contentType("application/json").content("""
            {"email":"limited-register@example.org","displayName":"Rate limited","password":"valid registration phrase"}
            """)).andExpect(status().isTooManyRequests()).andExpect(header().string("Retry-After", "900"));
        assertThat(database.sql("SELECT count(*) FROM users WHERE email = 'limited-register@example.org'")
            .query(Long.class).single()).isZero();
    }

    @Test
    void loginRateLimitCountsFailedAttemptsAcrossEmailCapitalization() throws Exception {
        String address = "login-rate-limit@example.org";
        String body = json.createObjectNode().put("email", address)
            .put("password", "invalid-password").toString();
        for (int count = 0; count < 10; count++) {
            mvc.perform(post("/api/v1/auth/login").contentType("application/json").content(body))
                .andExpect(status().isUnauthorized());
        }
        String alternateCase = json.createObjectNode().put("email", "LOGIN-RATE-LIMIT@example.org")
            .put("password", "invalid-password").toString();
        mvc.perform(post("/api/v1/auth/login").contentType("application/json").content(alternateCase))
            .andExpect(status().isTooManyRequests()).andExpect(header().string("Retry-After", "900"));
    }

    private RequestBuilder recoveryRequest(String email) {
        return post("/api/v1/auth/password-reset/request").contentType("application/json")
            .content(json.createObjectNode().put("email", email).toString());
    }

    @Test
    void workspaceMutationsAreScopedToTheAuthenticatedMember() throws Exception {
        String owner = bearer(register("owner@example.org"));
        String stranger = bearer(register("stranger@example.org"));
        String draft = """
            {"name":"Operations","description":"Internal processes"}
            """;
        MvcResult created = mvc.perform(post("/api/v1/workspaces").header("Authorization", owner)
            .contentType("application/json").content(draft))
            .andExpect(status().isCreated()).andExpect(jsonPath("$.role").value("OWNER")).andReturn();
        String location = created.getResponse().getHeader("Location");

        mvc.perform(get(location).header("Authorization", owner)).andExpect(status().isOk());
        mvc.perform(get(location).header("Authorization", stranger)).andExpect(status().isNotFound());
        mvc.perform(put(location).header("Authorization", stranger)
            .contentType("application/json").content(draft)).andExpect(status().isNotFound());
        mvc.perform(delete(location).header("Authorization", stranger)).andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/workspaces").header("Authorization", stranger))
            .andExpect(status().isOk()).andExpect(content().json("[]"));
        mvc.perform(delete(location).header("Authorization", owner)).andExpect(status().isNoContent());
        mvc.perform(get(location).header("Authorization", owner)).andExpect(status().isNotFound());
    }

    @Test
    void refreshReplayRevokesTheSessionAndCookieEndpointsRequireTheCustomHeader() throws Exception {
        MvcResult registration = register("session@example.org");
        MockCookie original = cookie(registration);
        assertThat(original.isHttpOnly()).isTrue();
        assertThat(original.getSecure()).isTrue();
        mvc.perform(post("/api/v1/auth/refresh").cookie(original)).andExpect(status().is4xxClientError());

        MvcResult renewal = mvc.perform(post("/api/v1/auth/refresh")
            .header("X-FlowForge-Session", "1").cookie(original)).andExpect(status().isOk()).andReturn();
        MockCookie rotated = cookie(renewal);
        assertThat(rotated.getValue()).isNotEqualTo(original.getValue());
        mvc.perform(post("/api/v1/auth/refresh").header("X-FlowForge-Session", "1").cookie(original))
            .andExpect(status().isUnauthorized());
        mvc.perform(post("/api/v1/auth/refresh").header("X-FlowForge-Session", "1").cookie(rotated))
            .andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/users/me").header("Authorization", bearer(renewal)))
            .andExpect(status().isUnauthorized());
    }

    @Test
    void invitationsRequireTheIntendedAccountAndEnforceRoleBoundaries() throws Exception {
        String owner = bearer(register("membership-owner@example.org"));
        String adminEmail = "membership-admin@example.org";
        String admin = bearer(register(adminEmail));
        String viewerEmail = "membership-viewer@example.org";
        String viewer = bearer(register(viewerEmail));
        String workspace = mvc.perform(post("/api/v1/workspaces").header("Authorization", owner)
            .contentType("application/json").content("{\"name\":\"Membership tests\"}"))
            .andExpect(status().isCreated()).andReturn().getResponse().getHeader("Location");
        assertThat(workspace).isNotNull();

        String adminToken = invitationToken(workspace, owner, adminEmail, "ADMIN");
        mvc.perform(get(workspace + "/invitations").header("Authorization", owner))
            .andExpect(status().isOk()).andExpect(jsonPath("$[0].token").doesNotExist());
        mvc.perform(acceptInvitation(workspace, viewer, adminToken)).andExpect(status().isNotFound());
        mvc.perform(acceptInvitation(workspace, admin, adminToken)).andExpect(status().isNoContent());
        mvc.perform(acceptInvitation(workspace, admin, adminToken)).andExpect(status().isNotFound());
        mvc.perform(invitationRequest(workspace, admin, viewerEmail, "ADMIN")).andExpect(status().isForbidden());

        String viewerToken = invitationToken(workspace, admin, viewerEmail, "VIEWER");
        mvc.perform(acceptInvitation(workspace, viewer, viewerToken)).andExpect(status().isNoContent());
        mvc.perform(get(workspace + "/members").header("Authorization", viewer))
            .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(3));
        mvc.perform(get(workspace + "/audit?category=invitation").header("Authorization", admin))
            .andExpect(status().isOk()).andExpect(jsonPath("$.events[0].action").value("invitation.accepted"))
            .andExpect(jsonPath("$.events[0].token").doesNotExist());
        mvc.perform(get(workspace + "/audit").header("Authorization", viewer)).andExpect(status().isForbidden());
        mvc.perform(put(workspace + "/members/" + accountId(viewer)).header("Authorization", admin)
            .contentType("application/json").content("{\"role\":\"OWNER\"}")).andExpect(status().isForbidden());
        mvc.perform(delete(workspace + "/members/" + accountId(owner)).header("Authorization", owner))
            .andExpect(status().isForbidden());

        String pendingEmail = "pending-invitation@example.org";
        String pendingToken = invitationToken(workspace, admin, pendingEmail, "EDITOR");
        mvc.perform(put(workspace + "/members/" + accountId(admin)).header("Authorization", owner)
            .contentType("application/json").content("{\"role\":\"EDITOR\"}")).andExpect(status().isNoContent());
        mvc.perform(get(workspace + "/audit?category=member").header("Authorization", owner))
            .andExpect(status().isOk()).andExpect(jsonPath("$.events[0].details.previousRole").value("ADMIN"))
            .andExpect(jsonPath("$.events[0].details.newRole").value("EDITOR"));
        mvc.perform(get(workspace + "/audit").header("Authorization", admin)).andExpect(status().isForbidden());
        mvc.perform(acceptInvitation(workspace, bearer(register(pendingEmail)), pendingToken))
            .andExpect(status().isNotFound());
        String revokedEmail = "revoked-invitation@example.org";
        MvcResult issued = mvc.perform(invitationRequest(workspace, owner, revokedEmail, "VIEWER"))
            .andExpect(status().isCreated()).andReturn();
        JsonNode revoked = json.readTree(issued.getResponse().getContentAsString());
        mvc.perform(delete(workspace + "/invitations/" + revoked.required("invitation").required("id").asText())
            .header("Authorization", owner)).andExpect(status().isNoContent());
        mvc.perform(acceptInvitation(workspace, bearer(register(revokedEmail)), revoked.required("token").asText()))
            .andExpect(status().isNotFound());
        mvc.perform(delete(workspace + "/members/" + accountId(viewer)).header("Authorization", owner))
            .andExpect(status().isNoContent());
        mvc.perform(get(workspace + "/members").header("Authorization", viewer)).andExpect(status().isNotFound());
    }

    private String accountId(String authorization) throws Exception {
        MvcResult response = mvc.perform(get("/api/v1/users/me").header("Authorization", authorization))
            .andExpect(status().isOk()).andReturn();
        return json.readTree(response.getResponse().getContentAsString()).required("id").asText();
    }

    private String invitationToken(String workspace, String authorization, String email, String role) throws Exception {
        MvcResult response = mvc.perform(invitationRequest(workspace, authorization, email, role))
            .andExpect(status().isCreated()).andReturn();
        return json.readTree(response.getResponse().getContentAsString()).required("token").asText();
    }

    private RequestBuilder invitationRequest(String workspace, String authorization, String email, String role) {
        String payload = json.createObjectNode().put("email", email).put("role", role).toString();
        return post(workspace + "/invitations").header("Authorization", authorization)
            .contentType("application/json").content(payload);
    }

    private RequestBuilder acceptInvitation(String workspace, String authorization, String token) {
        String payload = json.createObjectNode().put("token", token).toString();
        return post(workspace + "/invitations/accept").header("Authorization", authorization)
            .contentType("application/json").content(payload);
    }

    private MvcResult register(String email) throws Exception {
        String request = json.createObjectNode().put("email", email)
            .put("password", "integration-test-password").put("displayName", "Integration user").toString();
        return mvc.perform(post("/api/v1/auth/register").contentType("application/json").content(request))
            .andExpect(status().isCreated()).andReturn();
    }

    @Test
    void aUserCanUpdateTheirProfileAndRevokeOnlyTheirOwnSessions() throws Exception {
        MvcResult registration = register("profile@example.org");
        String current = bearer(registration);
        String otherSession = bearer(login("profile@example.org", "integration-test-password"));
        String stranger = bearer(register("unrelated@example.org"));

        mvc.perform(put("/api/v1/users/me").header("Authorization", current)
            .contentType("application/json").content("""
                {"displayName":"Operations lead"}
                """)).andExpect(status().isOk()).andExpect(jsonPath("$.displayName").value("Operations lead"));
        mvc.perform(get("/api/v1/users/me").header("Authorization", stranger))
            .andExpect(status().isOk()).andExpect(jsonPath("$.displayName").value("Integration user"));

        MvcResult result = mvc.perform(get("/api/v1/auth/sessions").header("Authorization", current))
            .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(2)).andReturn();
        String otherId = null;
        for (JsonNode session : json.readTree(result.getResponse().getContentAsString())) {
            if (!session.required("current").asBoolean()) {
                otherId = session.required("id").asText();
            }
        }
        assertThat(otherId).isNotNull();
        String target = "/api/v1/auth/sessions/" + otherId;
        mvc.perform(delete(target).header("Authorization", stranger)).andExpect(status().isNoContent());
        mvc.perform(get("/api/v1/users/me").header("Authorization", otherSession)).andExpect(status().isOk());
        mvc.perform(delete(target).header("Authorization", current)).andExpect(status().isNoContent());
        mvc.perform(get("/api/v1/users/me").header("Authorization", otherSession)).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/users/me").header("Authorization", current)).andExpect(status().isOk());
    }

    @Test
    void passwordChangeInvalidatesAccessAndRefreshTokens() throws Exception {
        String email = "password@example.org";
        MvcResult registration = register(email);
        String access = bearer(registration);
        String secondAccess = bearer(login(email, "integration-test-password"));
        MockCookie refresh = cookie(registration);
        mvc.perform(post("/api/v1/auth/password").header("Authorization", access)
            .contentType("application/json").content("""
                {"currentPassword":"wrong-password","newPassword":"updated-test-password"}
                """)).andExpect(status().isForbidden());
        mvc.perform(post("/api/v1/auth/password").header("Authorization", access)
            .contentType("application/json").content("""
                {"currentPassword":"integration-test-password","newPassword":"updated-test-password"}
                """)).andExpect(status().isNoContent());
        mvc.perform(get("/api/v1/users/me").header("Authorization", access)).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/users/me").header("Authorization", secondAccess)).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/v1/auth/refresh").header("X-FlowForge-Session", "1").cookie(refresh))
            .andExpect(status().isUnauthorized());
        mvc.perform(loginRequest(email, "integration-test-password")).andExpect(status().isUnauthorized());
        login(email, "updated-test-password");
    }

    private MvcResult login(String email, String password) throws Exception {
        return mvc.perform(loginRequest(email, password)).andExpect(status().isOk()).andReturn();
    }

    private RequestBuilder loginRequest(String email, String password) {
        String payload = json.createObjectNode().put("email", email).put("password", password).toString();
        return post("/api/v1/auth/login").contentType("application/json").content(payload);
    }

    private String bearer(MvcResult result) throws Exception {
        JsonNode payload = json.readTree(result.getResponse().getContentAsString());
        return "Bearer " + payload.required("accessToken").asText();
    }

    private MockCookie cookie(MvcResult result) {
        return MockCookie.parse(result.getResponse().getHeader("Set-Cookie"));
    }
}
