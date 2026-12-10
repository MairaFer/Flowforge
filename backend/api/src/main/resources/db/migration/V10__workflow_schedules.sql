CREATE TABLE schedules (
    id uuid PRIMARY KEY,
    workflow_id uuid NOT NULL,
    version integer NOT NULL,
    trigger_id varchar(100) NOT NULL,
    mode varchar(10) NOT NULL,
    interval_minutes integer,
    cron varchar(120),
    time_zone varchar(100) NOT NULL,
    enabled boolean NOT NULL,
    next_run_at timestamptz,
    last_execution_id uuid REFERENCES workflow_executions(id) ON DELETE SET NULL,
    created_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    updated_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    FOREIGN KEY (workflow_id, version) REFERENCES workflow_versions(workflow_id, version) ON DELETE CASCADE,
    CHECK ((mode = 'INTERVAL' AND interval_minutes BETWEEN 1 AND 525600 AND interval_minutes IS NOT NULL AND cron IS NULL)
        OR (mode = 'CRON' AND interval_minutes IS NULL AND cron IS NOT NULL)),
    CHECK (enabled = (next_run_at IS NOT NULL))
);
CREATE INDEX schedule_due_idx ON schedules(next_run_at, id) WHERE enabled;
CREATE INDEX schedule_workflow_idx ON schedules(workflow_id, id);
CREATE INDEX schedule_last_execution_idx ON schedules(last_execution_id) WHERE last_execution_id IS NOT NULL;
