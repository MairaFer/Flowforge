package dev.flowforge.worker;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.flowforge.engine.execution.WorkflowEngine.StepResult;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
class NodeTaskStore {
    private final JdbcClient database;
    private final ObjectMapper json;

    NodeTaskStore(JdbcClient database, ObjectMapper json) {
        this.database = database;
        this.json = json;
    }

    void create(UUID execution, String node) {
        database.sql("""
            INSERT INTO node_tasks(execution_id, node_id, status) VALUES (:id, :node, 'WAITING')
            """).param("id", execution).param("node", node).update();
    }

    boolean lockQueued(UUID execution, String node, int attempt) {
        return database.sql("""
            SELECT node_id FROM node_tasks WHERE execution_id = :id AND node_id = :node
              AND status = 'QUEUED' AND delivery_attempt = :attempt FOR UPDATE
            """).param("id", execution).param("node", node).param("attempt", attempt)
            .query(String.class).optional().isPresent();
    }

    OffsetDateTime retry(UUID execution, String node, int delayMillis) {
        database.sql("""
            UPDATE node_tasks SET delivery_attempt = delivery_attempt + 1
            WHERE execution_id = :id AND node_id = :node
            """).param("id", execution).param("node", node).update();
        return database.sql("""
            UPDATE outbox_events SET attempts = 0, published_at = NULL,
                available_at = clock_timestamp() + (:delay * interval '1 millisecond')
            WHERE execution_id = :id AND node_id = :node RETURNING available_at
            """).param("id", execution).param("node", node).param("delay", delayMillis)
            .query(OffsetDateTime.class).single();
    }

    void queue(UUID execution, String node) {
        database.sql("""
            UPDATE node_tasks SET status = 'QUEUED' WHERE execution_id = :id AND node_id = :node
            """).param("id", execution).param("node", node).update();
        database.sql("INSERT INTO outbox_events(execution_id, node_id) VALUES (:id, :node)")
            .param("id", execution).param("node", node).update();
    }

    Map<String, Task> all(UUID execution) {
        Map<String, Task> tasks = new LinkedHashMap<>();
        database.sql("""
            SELECT node_id, status, result, result_bytes FROM node_tasks WHERE execution_id = :id
            """).param("id", execution).query((row, index) -> new Task(row.getString("node_id"),
                row.getString("status"), row.getString("result"), row.getInt("result_bytes")))
            .list().forEach(task -> tasks.put(task.node(), task));
        return tasks;
    }

    Map<String, StepResult> results(Map<String, Task> tasks) {
        Map<String, StepResult> results = new LinkedHashMap<>();
        tasks.values().stream().filter(Task::complete).forEach(task -> {
            try {
                results.put(task.node(), json.readValue(task.result(), StepResult.class));
            } catch (JsonProcessingException exception) {
                throw new IllegalStateException("Cannot read persisted node result", exception);
            }
        });
        return results;
    }

    Task finish(UUID execution, String node, StepResult step) {
        String result = encode(step);
        int bytes = result.getBytes(StandardCharsets.UTF_8).length;
        database.sql("""
            UPDATE node_tasks SET status = :status, result = CAST(:result AS jsonb), result_bytes = :bytes
            WHERE execution_id = :id AND node_id = :node
            """).param("status", step.run().status().name()).param("result", result).param("bytes", bytes)
            .param("id", execution).param("node", node).update();
        database.sql("DELETE FROM outbox_events WHERE execution_id = :id AND node_id = :node")
            .param("id", execution).param("node", node).update();
        return new Task(node, step.run().status().name(), result, bytes);
    }

    int resultSize(StepResult result) {
        return encode(result).getBytes(StandardCharsets.UTF_8).length;
    }

    private String encode(StepResult result) {
        try {
            return json.writeValueAsString(result);
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("Cannot serialize node result", exception);
        }
    }

    record Task(String node, String status, String result, int bytes) {
        boolean complete() {
            return result != null;
        }
    }
}
