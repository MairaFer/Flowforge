CREATE TABLE workflows (
    id uuid PRIMARY KEY,
    workspace_id uuid NOT NULL REFERENCES workspaces(id) ON DELETE CASCADE,
    name varchar(100) NOT NULL,
    description varchar(1000) NOT NULL,
    draft jsonb NOT NULL,
    draft_revision bigint NOT NULL DEFAULT 1 CHECK (draft_revision > 0),
    updated_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX workflows_workspace_updated_idx ON workflows(workspace_id, updated_at DESC, id);

CREATE TABLE workflow_versions (
    workflow_id uuid NOT NULL REFERENCES workflows(id) ON DELETE CASCADE,
    version integer NOT NULL CHECK (version > 0),
    draft_revision bigint NOT NULL CHECK (draft_revision > 0),
    name varchar(100) NOT NULL,
    description varchar(1000) NOT NULL,
    definition jsonb NOT NULL,
    published_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (workflow_id, version),
    UNIQUE (workflow_id, draft_revision)
);

CREATE TABLE workflow_executions (
    id uuid PRIMARY KEY,
    workflow_id uuid NOT NULL,
    version integer NOT NULL,
    status varchar(10) NOT NULL CHECK (status IN ('SUCCESS', 'FAILED')),
    trigger_id varchar(100) NOT NULL,
    started_at timestamptz NOT NULL,
    finished_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    report jsonb NOT NULL,
    FOREIGN KEY (workflow_id, version) REFERENCES workflow_versions(workflow_id, version) ON DELETE CASCADE
);
CREATE INDEX workflow_executions_workflow_started_idx ON workflow_executions(workflow_id, started_at DESC, id);
