ALTER TABLE workflow_executions
    DROP CONSTRAINT workflow_execution_status_check,
    ADD CONSTRAINT workflow_execution_status_check CHECK (
        (status = 'QUEUED' AND queued_payload IS NOT NULL AND finished_at IS NULL AND report IS NULL)
        OR
        (status IN ('SUCCESS', 'FAILED', 'CANCELLED') AND queued_payload IS NULL
            AND finished_at IS NOT NULL AND report IS NOT NULL)
    );

CREATE TABLE execution_controls (
    execution_id uuid PRIMARY KEY REFERENCES workflow_executions(id) ON DELETE CASCADE,
    attempt integer NOT NULL DEFAULT 0 CHECK (attempt >= 0),
    cancel_requested boolean NOT NULL DEFAULT false
);
INSERT INTO execution_controls(execution_id)
SELECT id FROM workflow_executions WHERE status = 'QUEUED';

CREATE TABLE execution_events (
    id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    execution_id uuid NOT NULL REFERENCES workflow_executions(id) ON DELETE CASCADE,
    attempt integer NOT NULL CHECK (attempt > 0),
    node_id varchar(100) NOT NULL,
    status varchar(10) NOT NULL CHECK (status IN ('RUNNING', 'SUCCESS', 'FAILED', 'SKIPPED', 'CANCELLED')),
    occurred_at timestamptz NOT NULL DEFAULT clock_timestamp()
);
CREATE INDEX execution_events_attempt_idx ON execution_events(execution_id, attempt, id DESC);
