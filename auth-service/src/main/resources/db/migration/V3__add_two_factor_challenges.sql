-- =============================================================================
-- Challenged Login (2FA) Replay & Brute-Force Protection (V3)
-- =============================================================================

ALTER TABLE two_factor_secrets
    ADD COLUMN last_used_step BIGINT;

CREATE TABLE two_factor_challenges (
    id UUID PRIMARY KEY NOT NULL,
    user_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    jti VARCHAR(64) NOT NULL UNIQUE,
    expires_at TIMESTAMPTZ NOT NULL,
    attempts INTEGER NOT NULL DEFAULT 0,
    used BOOLEAN NOT NULL DEFAULT FALSE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX idx_two_factor_challenges_user ON two_factor_challenges(user_id);
CREATE INDEX idx_two_factor_challenges_expires ON two_factor_challenges(expires_at);
