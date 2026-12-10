package dev.flowforge.worker;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.flowforge.engine.execution.LocalExecutors;
import dev.flowforge.engine.execution.WorkflowEngine;
import dev.flowforge.engine.execution.WorkflowEngine.Observer;
import dev.flowforge.engine.execution.WorkflowEngine.ErrorCode;
import dev.flowforge.engine.execution.WorkflowEngine.Plan;
import dev.flowforge.engine.execution.WorkflowEngine.Status;
import dev.flowforge.engine.execution.WorkflowEngine.StepResult;
import dev.flowforge.engine.graph.WorkflowGraph.Node;
import dev.flowforge.worker.NodeTaskStore.Task;
import dev.flowforge.workflows.domain.WorkflowDefinition;
import dev.flowforge.workflows.domain.WorkflowDefinition.Policy;
import java.time.OffsetDateTime;
import java.util.Map;
import java.util.HashMap;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class ExecutionRunner {
    private static final int MAX_RESULT_BYTES = 2 * 1024 * 1024;
    private static final String OPEN_EXECUTION = """
        SELECT e.workflow_id, e.version, e.trigger_id, e.queued_payload, e.started_at, v.definition, c.attempt
        FROM workflow_executions e
        JOIN workflow_versions v ON v.workflow_id = e.workflow_id AND v.version = e.version
        JOIN execution_controls c ON c.execution_id = e.id
        WHERE e.id = :id AND e.status = 'QUEUED'
        """;
    private static final RowMapper<Job> JOB = (row, index) -> new Job(row.getObject("workflow_id", UUID.class),
        row.getInt("version"), row.getString("trigger_id"), row.getString("queued_payload"),
        row.getObject("started_at", OffsetDateTime.class), row.getString("definition"), row.getInt("attempt"));
    private final JdbcClient database;
    private final ObjectMapper json;
    private final ExecutionProgress progress;
    private final NodeTaskStore tasks;
    private final TimedInvocation invocation;
    private final WorkflowEngine engine = new WorkflowEngine(LocalExecutors.registry());

    ExecutionRunner(JdbcClient database, ObjectMapper json, ExecutionProgress progress, NodeTaskStore tasks,
                    TimedInvocation invocation) {
        this.database = database;
        this.json = json;
        this.progress = progress;
        this.tasks = tasks;
        this.invocation = invocation;
    }

    @Transactional(timeout = 30)
    public void run(UUID id) {
        var pending = database.sql(OPEN_EXECUTION + " FOR NO KEY UPDATE OF e").param("id", id).query(JOB).optional();
        if (pending.isEmpty()) {
            return;
        }
        Job job = pending.orElseThrow();
        Plan plan;
        try {
            plan = prepare(id, job).plan();
        } catch (JsonProcessingException | IllegalArgumentException exception) {
            progress.lockForCompletion(id);
            finish(id, "FAILED", """
                {"nodes":{},"error":"INVALID_EXECUTION_DEFINITION"}
                """);
            return;
        }
        if (!tasks.all(id).isEmpty()) {
            removeBootstrapEvent(id);
            return;
        }
        progress.begin(id);
        database.sql("UPDATE workflow_executions SET started_at = clock_timestamp() WHERE id = :id")
            .param("id", id).update();
        for (Node node : plan.graph().topologicalOrder()) {
            tasks.create(id, node.id());
        }
        for (Node trigger : plan.graph().triggers()) {
            tasks.queue(id, trigger.id());
        }
        removeBootstrapEvent(id);
    }

    @Transactional(timeout = 30)
    public void runNode(UUID id, String nodeId, int nodeAttempt) {
        if (!tasks.lockQueued(id, nodeId, nodeAttempt)) {
            return;
        }
        Job job = findOpen(id).orElseThrow();
        Prepared prepared;
        try {
            prepared = prepare(id, job);
        } catch (JsonProcessingException | IllegalArgumentException exception) {
            throw new IllegalStateException("Cannot read the scheduled workflow version", exception);
        }
        Plan plan = prepared.plan();
        Policy policy = prepared.policies().getOrDefault(nodeId, Policy.DEFAULT);
        Node node = plan.graph().topologicalOrder().stream().filter(candidate -> nodeId.equals(candidate.id()))
            .findFirst().orElseThrow();
        Map<String, Task> before = tasks.all(id);
        Status stopped = stopStatus(id, before);
        StepResult step = stopped == null
            ? plan.executeNode(node, tasks.results(before), observer(id, job.attempt(), nodeAttempt),
                (executor, input) -> invocation.execute(executor, input, policy.timeoutMs()))
            : StepResult.empty(stopped);

        progress.lockForCompletion(id);
        Map<String, Task> current = tasks.all(id);
        ErrorCode error = step.run().error();
        if ((error == ErrorCode.NODE_TIMEOUT || error == ErrorCode.EXECUTOR_FAILED)
            && nodeAttempt < policy.maxAttempts() && stopStatus(id, current) == null) {
            OffsetDateTime next = tasks.retry(id, nodeId, retryDelay(policy.initialDelayMs(), nodeAttempt));
            progress.retrying(id, job.attempt(), nodeId, nodeAttempt, error, next);
            return;
        }
        int allocated = current.values().stream().mapToInt(Task::bytes).sum();
        if (allocated + tasks.resultSize(step) > MAX_RESULT_BYTES) {
            step = StepResult.dataLimit();
        }
        current.put(nodeId, tasks.finish(id, nodeId, step));
        progress.recordInTransaction(id, job.attempt(), nodeId, nodeAttempt, step.run().status(), step.run().error());
        settle(id, job, plan, current);
    }

    private void settle(UUID id, Job job, Plan plan, Map<String, Task> current) {
        Status stopped = stopStatus(id, current);
        for (Node node : plan.graph().topologicalOrder()) {
            Task task = current.get(node.id());
            if (!task.status().equals("WAITING")) {
                continue;
            }
            if (stopped != null) {
                current.put(node.id(), tasks.finish(id, node.id(), StepResult.empty(stopped)));
                progress.recordInTransaction(id, job.attempt(), node.id(), 1, stopped, null);
            } else if (plan.graph().incoming(node.id()).stream().allMatch(edge -> current.get(edge.source()).complete())) {
                tasks.queue(id, node.id());
            }
        }
        if (current.values().stream().allMatch(Task::complete)) {
            var report = plan.finish(job.startedAt().toInstant(), tasks.results(current));
            try {
                finish(id, report.status().name(), json.writeValueAsString(report));
            } catch (JsonProcessingException exception) {
                throw new IllegalStateException("Cannot serialize execution report", exception);
            }
        }
    }

    private Status stopStatus(UUID id, Map<String, Task> current) {
        if (current.values().stream().anyMatch(task -> task.status().equals("FAILED"))) {
            return Status.SKIPPED;
        }
        return progress.cancellationRequested(id) ? Status.CANCELLED : null;
    }

    private Observer observer(UUID id, int attempt, int nodeAttempt) {
        return new Observer() {
            @Override
            public boolean isCancellationRequested() {
                return progress.cancellationRequested(id);
            }

            @Override
            public void onNodeStatus(String nodeId, Status status) {
                progress.record(id, attempt, nodeId, nodeAttempt, status);
            }
        };
    }

    private Optional<Job> findOpen(UUID id) {
        return database.sql(OPEN_EXECUTION).param("id", id).query(JOB).optional();
    }

    private Prepared prepare(UUID id, Job job) throws JsonProcessingException {
        WorkflowDefinition definition = json.readValue(job.definition(), WorkflowDefinition.class);
        Plan plan = engine.plan(new WorkflowEngine.Request(id, job.workflow(), job.version(), definition.graph(),
            job.trigger(), json.readTree(job.payload()), definition.configurations()));
        Map<String, Policy> policies = new HashMap<>();
        for (WorkflowDefinition.Node node : definition.nodes()) {
            if (node.policy() != null) {
                policies.put(node.id(), node.policy());
            }
        }
        return new Prepared(plan, policies);
    }

    static int retryDelay(int baseMillis, int failedAttempt) {
        int ceiling = Math.min(60_000, baseMillis << (failedAttempt - 1));
        return ThreadLocalRandom.current().nextInt(ceiling / 2, ceiling + 1);
    }

    private void finish(UUID id, String status, String report) {
        database.sql("""
            UPDATE workflow_executions SET status = :status, finished_at = clock_timestamp(),
                report = CAST(:report AS jsonb), queued_payload = NULL WHERE id = :id
            """).param("status", status).param("report", report).param("id", id).update();
        database.sql("DELETE FROM node_tasks WHERE execution_id = :id").param("id", id).update();
        removeBootstrapEvent(id);
    }

    private void removeBootstrapEvent(UUID id) {
        database.sql("DELETE FROM outbox_events WHERE execution_id = :id AND node_id IS NULL")
            .param("id", id).update();
    }

    private record Job(UUID workflow, int version, String trigger, String payload, OffsetDateTime startedAt,
                       String definition, int attempt) {}
    private record Prepared(Plan plan, Map<String, Policy> policies) {}
}
