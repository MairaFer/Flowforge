ALTER TABLE workflow_executions
    ADD COLUMN requested_at timestamptz,
    ADD COLUMN replay_payload jsonb,
    ADD COLUMN replay_expires_at timestamptz,
    ADD COLUMN replayed_from uuid REFERENCES workflow_executions(id) ON DELETE SET NULL,
    ADD CONSTRAINT workflow_execution_replay_check CHECK (
        (replay_payload IS NULL) = (replay_expires_at IS NULL)
    );

UPDATE workflow_executions SET requested_at = started_at;
ALTER TABLE workflow_executions
    ALTER COLUMN requested_at SET DEFAULT clock_timestamp(),
    ALTER COLUMN requested_at SET NOT NULL;

UPDATE workflow_executions
SET replay_payload = COALESCE(queued_payload, report -> 'nodes' -> trigger_id -> 'outputs' -> 'out'),
    replay_expires_at = requested_at + interval '7 days'
WHERE requested_at > now() - interval '7 days'
  AND COALESCE(queued_payload, report -> 'nodes' -> trigger_id -> 'outputs' -> 'out') IS NOT NULL;

CREATE INDEX execution_replay_expiry_idx ON workflow_executions(replay_expires_at)
    WHERE replay_expires_at IS NOT NULL;
CREATE INDEX execution_replayed_from_idx ON workflow_executions(replayed_from)
    WHERE replayed_from IS NOT NULL;
CREATE INDEX execution_timeline_idx ON execution_events(execution_id, id DESC);
CREATE INDEX execution_history_idx ON workflow_executions(workflow_id, requested_at DESC, id);
