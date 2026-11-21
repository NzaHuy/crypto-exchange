-- Enforce idempotency deduplication constraint on blockchain transaction hashes
CREATE UNIQUE INDEX uq_transactions_tx_hash ON transactions(tx_hash) WHERE tx_hash IS NOT NULL;
