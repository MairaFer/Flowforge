CREATE TABLE password_reset_tokens (
    user_id uuid PRIMARY KEY REFERENCES users(id) ON DELETE CASCADE,
    token_hash varchar(64) NOT NULL UNIQUE,
    expires_at timestamptz NOT NULL
);
CREATE INDEX password_reset_expiry_idx ON password_reset_tokens(expires_at);
CREATE INDEX refresh_tokens_expiry_idx ON refresh_tokens(expires_at);

CREATE TABLE auth_rate_limits (
    operation varchar(30) NOT NULL,
    scope varchar(12) NOT NULL,
    subject_hash varchar(64) NOT NULL,
    window_start timestamptz NOT NULL,
    attempts integer NOT NULL CHECK (attempts > 0),
    PRIMARY KEY (operation, scope, subject_hash, window_start)
);
CREATE INDEX auth_rate_limits_window_idx ON auth_rate_limits(window_start);
