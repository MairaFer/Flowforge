ALTER TABLE audit_logs ADD COLUMN details jsonb NOT NULL DEFAULT '{}'::jsonb;
