CREATE TABLE credentials (
    id uuid PRIMARY KEY,
    workspace_id uuid NOT NULL REFERENCES workspaces(id) ON DELETE CASCADE,
    name varchar(100) NOT NULL,
    kind varchar(20) NOT NULL CHECK (kind IN ('API_KEY', 'BEARER', 'BASIC', 'SMTP', 'POSTGRES', 'WEBHOOK_SECRET')),
    key_id varchar(32) NOT NULL,
    nonce bytea NOT NULL CHECK (octet_length(nonce) = 12),
    ciphertext bytea NOT NULL CHECK (octet_length(ciphertext) >= 16),
    created_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    updated_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    UNIQUE (workspace_id, name)
);
CREATE UNIQUE INDEX credential_nonce_idx ON credentials(key_id, nonce);
CREATE INDEX credential_workspace_idx ON credentials(workspace_id, created_at DESC, id);

CREATE TABLE audit_logs (
    id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    workspace_id uuid NOT NULL REFERENCES workspaces(id) ON DELETE CASCADE,
    actor_id uuid REFERENCES users(id) ON DELETE SET NULL,
    action varchar(60) NOT NULL,
    resource_id uuid NOT NULL,
    created_at timestamptz NOT NULL DEFAULT clock_timestamp()
);
CREATE INDEX audit_workspace_idx ON audit_logs(workspace_id, id DESC);
CREATE INDEX audit_actor_idx ON audit_logs(actor_id) WHERE actor_id IS NOT NULL;
