-- Enforce composite index to optimize keyset cursor pagination with tie-breaker
CREATE INDEX idx_transactions_user_pagination ON transactions(user_id, created_at DESC, id DESC);
