package dev.flowforge.worker;

import dev.flowforge.engine.execution.WorkflowEngine.Status;
import dev.flowforge.engine.execution.WorkflowEngine.ErrorCode;
import java.time.OffsetDateTime;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Component
class ExecutionProgress {
    private final JdbcClient database;

    ExecutionProgress(JdbcClient database) {
        this.database = database;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public int begin(UUID execution) {
        return database.sql("""
            UPDATE execution_controls SET attempt = attempt + 1 WHERE execution_id = :id RETURNING attempt
            """).param("id", execution).query(Integer.class).single();
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void record(UUID execution, int attempt, String node, int nodeAttempt, Status status) {
        recordInTransaction(execution, attempt, node, nodeAttempt, status, null);
    }

    void recordInTransaction(UUID execution, int attempt, String node, int nodeAttempt, Status status, ErrorCode error) {
        append(execution, attempt, node, nodeAttempt, status.name(), error, null);
    }

    void retrying(UUID execution, int attempt, String node, int nodeAttempt, ErrorCode error, OffsetDateTime next) {
        append(execution, attempt, node, nodeAttempt, "RETRYING", error, next);
    }

    private void append(UUID execution, int attempt, String node, int nodeAttempt, String status, ErrorCode error,
                        OffsetDateTime next) {
        database.sql("""
            INSERT INTO execution_events(execution_id, attempt, node_id, node_attempt, status, error_code, next_attempt_at)
            VALUES (:id, :attempt, :node, :nodeAttempt, :status, :error, :next)
            """).param("id", execution).param("attempt", attempt).param("node", node)
            .param("nodeAttempt", nodeAttempt).param("status", status)
            .param("error", error == null ? null : error.name()).param("next", next).update();
    }

    boolean cancellationRequested(UUID execution) {
        return database.sql("SELECT cancel_requested FROM execution_controls WHERE execution_id = :id")
            .param("id", execution).query(Boolean.class).single();
    }

    void lockForCompletion(UUID execution) {
        database.sql("SELECT execution_id FROM execution_controls WHERE execution_id = :id FOR UPDATE")
            .param("id", execution).query(UUID.class).single();
    }
}
