package dev.flowforge.worker;

import dev.flowforge.engine.execution.NodeExecutor;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.TimeoutException;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;

@SpringBootTest
@Testcontainers
class ExecutionWorkerIntegrationTest {
    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:17-alpine");

    @Container
    static final GenericContainer<?> RABBIT = new GenericContainer<>(DockerImageName.parse("rabbitmq:4.2-alpine"))
        .withEnv("RABBITMQ_DEFAULT_USER", "flowforge").withEnv("RABBITMQ_DEFAULT_PASS", "test-rabbit-password")
        .withExposedPorts(5672);

    @DynamicPropertySource
    static void configuration(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("spring.rabbitmq.host", RABBIT::getHost);
        registry.add("spring.rabbitmq.port", () -> RABBIT.getMappedPort(5672));
        registry.add("spring.rabbitmq.password", () -> "test-rabbit-password");
    }

    @Autowired JdbcClient database;
    @Autowired ExecutionRunner runner;
    @MockitoSpyBean TimedInvocation invocation;

    @Test
    void dispatchesTheOutboxThroughRabbitAndIgnoresAnAlreadyCompletedExecution() {
        UUID execution = enqueue(false);
        await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> assertThat(database.sql("""
            SELECT status FROM workflow_executions WHERE id = :id
            """).param("id", execution).query(String.class).single()).isEqualTo("SUCCESS"));
        runner.run(execution);
        assertThat(database.sql("""
            SELECT report #>> '{nodes,start,outputs,out,order}' FROM workflow_executions
            WHERE id = :id AND queued_payload IS NULL
            """).param("id", execution).query(String.class).single()).isEqualTo("42");
        assertThat(database.sql("SELECT count(*) FROM outbox_events WHERE execution_id = :id")
            .param("id", execution).query(Long.class).single()).isZero();
        assertThat(database.sql("SELECT status FROM execution_events WHERE execution_id = :id ORDER BY id")
            .param("id", execution).query(String.class).list()).containsExactly("RUNNING", "SUCCESS");
    }

    @Test
    void dispatchesBothBranchesAndQueuesTheMergeAfterTheirResults() {
        UUID execution = enqueue(false, """
            {"nodes":[{"id":"start","type":"manual"},
              {"id":"left","type":"generate-json","config":{"value":1}},
              {"id":"right","type":"generate-json","config":{"value":2}},
              {"id":"join","type":"merge"}],
             "edges":[{"source":"start","sourcePort":"out","target":"left","targetPort":"in"},
              {"source":"start","sourcePort":"out","target":"right","targetPort":"in"},
              {"source":"left","sourcePort":"out","target":"join","targetPort":"left"},
              {"source":"right","sourcePort":"out","target":"join","targetPort":"right"}]}
            """);
        await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> assertThat(database.sql("""
            SELECT (report #> '{nodes,join,outputs,out}') = '[1,2]'::jsonb FROM workflow_executions
            WHERE id = :id AND status = 'SUCCESS'
            """).param("id", execution).query(Boolean.class).optional()).contains(true));
        assertThat(database.sql("""
            SELECT node_id FROM execution_events WHERE execution_id = :id AND status = 'SUCCESS' ORDER BY id
            """).param("id", execution).query(String.class).list()).startsWith("start").endsWith("join");
    }

    @Test
    void retriesATimeoutAndRejectsThePreviousAttemptDelivery() throws TimeoutException {
        doThrow(new TimeoutException())
            .doAnswer(call -> call.<NodeExecutor>getArgument(0).execute(call.getArgument(1)))
            .when(invocation).execute(any(), any(), eq(55));
        UUID execution = enqueue(false, """
            {"nodes":[{"id":"start","type":"manual",
              "policy":{"timeoutMs":55,"maxAttempts":2,"initialDelayMs":1500}}],"edges":[]}
            """);
        await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> assertThat(database.sql("""
            SELECT error_code FROM execution_events
            WHERE execution_id = :id AND status = 'RETRYING' AND node_attempt = 1 AND next_attempt_at IS NOT NULL
            """).param("id", execution).query(String.class).optional()).contains("NODE_TIMEOUT"));
        runner.runNode(execution, "start", 1);
        await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> assertThat(database.sql("""
            SELECT status FROM workflow_executions WHERE id = :id
            """).param("id", execution).query(String.class).single()).isEqualTo("SUCCESS"));
        assertThat(database.sql("""
            SELECT status || ':' || node_attempt FROM execution_events WHERE execution_id = :id ORDER BY id
            """).param("id", execution).query(String.class).list())
            .containsExactly("RUNNING:1", "RETRYING:1", "RUNNING:2", "SUCCESS:2");
    }

    @Test
    void persistsCancellationRequestedBeforeTheWorkerStarts() {
        UUID execution = enqueue(true);
        await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> assertThat(database.sql("""
            SELECT status FROM workflow_executions WHERE id = :id
            """).param("id", execution).query(String.class).single()).isEqualTo("CANCELLED"));
        assertThat(database.sql("SELECT status FROM execution_events WHERE execution_id = :id ORDER BY id")
            .param("id", execution).query(String.class).list()).containsExactly("CANCELLED");
    }

    private UUID enqueue(boolean cancelRequested) {
        return enqueue(cancelRequested, "{\"nodes\":[{\"id\":\"start\",\"type\":\"manual\"}],\"edges\":[]}");
    }

    private UUID enqueue(boolean cancelRequested, String definition) {
        UUID workspace = UUID.randomUUID();
        UUID workflow = UUID.randomUUID();
        UUID execution = UUID.randomUUID();
        database.sql("INSERT INTO workspaces(id, name) VALUES (:id, 'Test')").param("id", workspace).update();
        database.sql("""
            INSERT INTO workflows(id, workspace_id, name, description, draft)
            VALUES (:id, :workspace, 'Test', '', '{}'::jsonb)
            """).param("id", workflow).param("workspace", workspace).update();
        database.sql("""
            INSERT INTO workflow_versions(workflow_id, version, draft_revision, name, description, definition)
            VALUES (:id, 1, 1, 'Test', '', CAST(:definition AS jsonb))
            """).param("id", workflow).param("definition", definition).update();
        database.sql("""
            INSERT INTO workflow_executions(id, workflow_id, version, status, trigger_id, started_at,
                finished_at, queued_payload)
            VALUES (:id, :workflow, 1, 'QUEUED', 'start', clock_timestamp(), NULL, '{"order":42}'::jsonb)
            """).param("id", execution).param("workflow", workflow).update();
        database.sql("INSERT INTO execution_controls(execution_id, cancel_requested) VALUES (:id, :cancel)")
            .param("id", execution).param("cancel", cancelRequested).update();
        database.sql("INSERT INTO outbox_events(execution_id) VALUES (:id)").param("id", execution).update();
        return execution;
    }
}
