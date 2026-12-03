-- Refresh tokens become server-side state. Until now they were stateless JWTs: a stolen one could be
-- refreshed forever, and neither logout nor a password change could end that session.
-- Only the SHA-256 hash is stored, so a database leak hands out no usable token.
CREATE TABLE refresh_token (
    token_id   SERIAL PRIMARY KEY,
    token_hash VARCHAR(64) NOT NULL UNIQUE,
    user_id    INTEGER NOT NULL REFERENCES app_user(user_id) ON DELETE CASCADE,
    expires_at TIMESTAMP WITH TIME ZONE NOT NULL,
    created_at TIMESTAMP WITH TIME ZONE DEFAULT NOW() NOT NULL,
    -- Set on the first rotation; the token stays refreshable for a short grace window after it.
    used_at    TIMESTAMP WITH TIME ZONE
);

CREATE INDEX idx_refresh_token_user_id ON refresh_token(user_id);
CREATE INDEX idx_refresh_token_expires_at ON refresh_token(expires_at);

-- Password reset tokens are stored hashed from now on, so the raw ones already in the table could
-- never match again. They live 30 minutes; anyone mid-reset requests a new link.
DELETE FROM password_reset_token;
