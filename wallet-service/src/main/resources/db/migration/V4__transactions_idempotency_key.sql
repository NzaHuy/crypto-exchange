-- Add optional per-user idempotency key for withdrawal deduplication
ALTER TABLE transactions ADD COLUMN idempotency_key VARCHAR(255);

CREATE UNIQUE INDEX uq_transactions_user_idempotency_key
    ON transactions(user_id, idempotency_key)
    WHERE idempotency_key IS NOT NULL;
