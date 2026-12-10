package dev.flowforge.workflows.application;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
class ExecutionPayloadCleanup {
    private final JdbcClient database;

    ExecutionPayloadCleanup(JdbcClient database) {
        this.database = database;
    }

    @Scheduled(initialDelay = 60_000, fixedDelay = 60_000)
    void removeExpiredReplayPayloads() {
        database.sql("""
            WITH expired AS (
                SELECT id FROM workflow_executions
                WHERE replay_expires_at <= clock_timestamp()
                ORDER BY replay_expires_at LIMIT 500 FOR UPDATE SKIP LOCKED
            )
            UPDATE workflow_executions e SET replay_payload = NULL, replay_expires_at = NULL
            FROM expired WHERE e.id = expired.id
            """).update();
    }
}
