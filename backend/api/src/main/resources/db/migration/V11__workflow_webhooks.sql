CREATE TABLE webhook_endpoints (
    id uuid PRIMARY KEY,
    workflow_id uuid NOT NULL,
    version integer NOT NULL,
    trigger_id varchar(100) NOT NULL,
    method varchar(5) NOT NULL CHECK (method IN ('POST', 'PUT', 'PATCH')),
    response_status integer NOT NULL CHECK (response_status IN (200, 202, 204)),
    token_hash varchar(64) NOT NULL,
    signing_required boolean NOT NULL,
    enabled boolean NOT NULL,
    created_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    FOREIGN KEY (workflow_id, version) REFERENCES workflow_versions(workflow_id, version) ON DELETE CASCADE
);
CREATE INDEX webhook_workflow_idx ON webhook_endpoints(workflow_id, id);

CREATE TABLE webhook_calls (
    id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    webhook_id uuid NOT NULL REFERENCES webhook_endpoints(id) ON DELETE CASCADE,
    execution_id uuid NOT NULL REFERENCES workflow_executions(id) ON DELETE CASCADE,
    signature varchar(64),
    received_at timestamptz NOT NULL DEFAULT clock_timestamp()
);
CREATE UNIQUE INDEX webhook_calls_signature_idx ON webhook_calls(webhook_id, signature) WHERE signature IS NOT NULL;
CREATE INDEX webhook_calls_received_idx ON webhook_calls(webhook_id, received_at DESC, id DESC);
CREATE INDEX webhook_calls_retention_idx ON webhook_calls(received_at);
CREATE INDEX webhook_calls_execution_idx ON webhook_calls(execution_id);
