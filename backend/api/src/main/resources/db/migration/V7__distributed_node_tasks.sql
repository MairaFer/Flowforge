CREATE TABLE node_tasks (
    execution_id uuid NOT NULL REFERENCES workflow_executions(id) ON DELETE CASCADE,
    node_id varchar(100) NOT NULL,
    status varchar(10) NOT NULL CHECK (status IN ('WAITING', 'QUEUED', 'SUCCESS', 'FAILED', 'SKIPPED', 'CANCELLED')),
    result jsonb,
    result_bytes integer NOT NULL DEFAULT 0 CHECK (result_bytes >= 0),
    PRIMARY KEY (execution_id, node_id),
    CHECK ((status IN ('WAITING', 'QUEUED') AND result IS NULL AND result_bytes = 0)
        OR (status IN ('SUCCESS', 'FAILED', 'SKIPPED', 'CANCELLED') AND result IS NOT NULL))
);

ALTER TABLE outbox_events DROP CONSTRAINT outbox_events_pkey;
ALTER TABLE outbox_events
    ADD COLUMN id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    ADD COLUMN node_id varchar(100),
    ADD CONSTRAINT outbox_node_task_fk FOREIGN KEY (execution_id, node_id)
        REFERENCES node_tasks(execution_id, node_id) ON DELETE CASCADE;
CREATE UNIQUE INDEX outbox_bootstrap_idx ON outbox_events(execution_id) WHERE node_id IS NULL;
CREATE UNIQUE INDEX outbox_node_idx ON outbox_events(execution_id, node_id) WHERE node_id IS NOT NULL;
DROP INDEX outbox_available_idx;
CREATE INDEX outbox_available_idx ON outbox_events(available_at, id);
