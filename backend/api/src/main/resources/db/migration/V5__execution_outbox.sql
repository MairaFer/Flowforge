ALTER TABLE workflow_executions
    DROP CONSTRAINT workflow_executions_status_check,
    ALTER COLUMN report DROP NOT NULL,
    ALTER COLUMN finished_at DROP NOT NULL,
    ADD COLUMN queued_payload jsonb,
    ADD CONSTRAINT workflow_execution_status_check CHECK (
        (status = 'QUEUED' AND queued_payload IS NOT NULL AND finished_at IS NULL AND report IS NULL)
        OR
        (status IN ('SUCCESS', 'FAILED') AND queued_payload IS NULL AND finished_at IS NOT NULL AND report IS NOT NULL)
    );

CREATE TABLE outbox_events (
    execution_id uuid PRIMARY KEY REFERENCES workflow_executions(id) ON DELETE CASCADE,
    available_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    published_at timestamptz,
    attempts integer NOT NULL DEFAULT 0 CHECK (attempts >= 0)
);
CREATE INDEX outbox_available_idx ON outbox_events(available_at, execution_id);
