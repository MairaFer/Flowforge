ALTER TABLE workflows ADD COLUMN state varchar(10) NOT NULL DEFAULT 'INACTIVE'
    CHECK (state IN ('ACTIVE', 'INACTIVE', 'ARCHIVED'));

UPDATE workflows w SET state = 'ACTIVE'
WHERE EXISTS (SELECT 1 FROM workflow_versions v WHERE v.workflow_id = w.id);

CREATE INDEX workflow_workspace_state_idx ON workflows(workspace_id, state, updated_at DESC, id);
