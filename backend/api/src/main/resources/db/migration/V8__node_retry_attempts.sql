ALTER TABLE node_tasks ADD COLUMN delivery_attempt integer NOT NULL DEFAULT 1 CHECK (delivery_attempt > 0);

ALTER TABLE execution_events
    DROP CONSTRAINT execution_events_status_check,
    ADD CONSTRAINT execution_events_status_check
        CHECK (status IN ('RUNNING', 'SUCCESS', 'FAILED', 'SKIPPED', 'CANCELLED', 'RETRYING')),
    ADD COLUMN node_attempt integer NOT NULL DEFAULT 1 CHECK (node_attempt > 0),
    ADD COLUMN error_code varchar(40),
    ADD COLUMN next_attempt_at timestamptz;
