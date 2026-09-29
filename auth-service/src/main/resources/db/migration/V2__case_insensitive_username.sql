-- =============================================================================
-- Auth Service V2 Migration (V2__case_insensitive_username.sql)
-- Enforce case-insensitive uniqueness on usernames to prevent impersonation
-- =============================================================================

CREATE UNIQUE INDEX idx_users_username_lower ON users (LOWER(username));
