-- =============================================================================
-- Wallet Service Base Migration Schema (V1__init.sql)
-- Target Database: wallet_db
-- =============================================================================

-- Balances table (per user per asset)
CREATE TABLE balances (
    id UUID PRIMARY KEY NOT NULL,
    user_id UUID NOT NULL,
    asset VARCHAR(10) NOT NULL,
    available NUMERIC(32,8) NOT NULL DEFAULT 0 CONSTRAINT chk_balances_available_non_negative CHECK (available >= 0),
    locked NUMERIC(32,8) NOT NULL DEFAULT 0 CONSTRAINT chk_balances_locked_non_negative CHECK (locked >= 0),
    version BIGINT NOT NULL DEFAULT 0,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uq_balances_user_asset UNIQUE (user_id, asset)
);

CREATE INDEX idx_balances_user ON balances(user_id);

-- Immutable, append-only double-entry ledger journal
CREATE TABLE ledger_entries (
    id UUID PRIMARY KEY NOT NULL,
    user_id UUID NOT NULL,
    asset VARCHAR(10) NOT NULL,
    entry_type VARCHAR(50) NOT NULL CONSTRAINT chk_ledger_entries_type CHECK (entry_type IN (
        'DEPOSIT', 'WITHDRAWAL', 'HOLD_PLACE', 'HOLD_RELEASE',
        'HOLD_CONSUME', 'TRADE_DEBIT', 'TRADE_CREDIT', 'FEE_DEBIT'
    )),
    amount NUMERIC(32,8) NOT NULL CONSTRAINT chk_ledger_entries_amount_positive CHECK (amount > 0),
    direction VARCHAR(10) NOT NULL CONSTRAINT chk_ledger_entries_direction CHECK (direction IN ('CREDIT', 'DEBIT')),
    balance_after NUMERIC(32,8) NOT NULL,
    locked_after NUMERIC(32,8) NOT NULL,
    source_type VARCHAR(50) NOT NULL,
    source_id VARCHAR(100) NOT NULL,
    description TEXT,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_ledger_entries_balance FOREIGN KEY (user_id, asset) REFERENCES balances(user_id, asset)
);

CREATE INDEX idx_ledger_entries_user_asset ON ledger_entries(user_id, asset, created_at DESC);
CREATE INDEX idx_ledger_entries_source ON ledger_entries(source_type, source_id);

-- Enforce append-only immutability for financial ledger journal
CREATE OR REPLACE FUNCTION prevent_ledger_entry_mutation()
RETURNS TRIGGER AS $$
BEGIN
    RAISE EXCEPTION 'ledger_entries is append-only: modifications and deletions are strictly forbidden';
END;
$$ LANGUAGE plpgsql;

CREATE TRIGGER trg_ledger_entries_immutable
BEFORE UPDATE OR DELETE ON ledger_entries
FOR EACH ROW
EXECUTE FUNCTION prevent_ledger_entry_mutation();

CREATE TRIGGER trg_ledger_entries_immutable_truncate
BEFORE TRUNCATE ON ledger_entries
FOR EACH STATEMENT
EXECUTE FUNCTION prevent_ledger_entry_mutation();

-- Transactions table (user-facing deposit/withdrawal history)
CREATE TABLE transactions (
    id UUID PRIMARY KEY NOT NULL,
    user_id UUID NOT NULL,
    type VARCHAR(20) NOT NULL CONSTRAINT chk_transactions_type CHECK (type IN ('DEPOSIT', 'WITHDRAWAL')),
    asset VARCHAR(10) NOT NULL,
    amount NUMERIC(32,8) NOT NULL CONSTRAINT chk_transactions_amount_positive CHECK (amount > 0),
    fee NUMERIC(32,8) NOT NULL DEFAULT 0,
    status VARCHAR(20) NOT NULL CONSTRAINT chk_transactions_status CHECK (status IN ('PENDING', 'COMPLETED', 'FAILED', 'CANCELLED')),
    tx_hash VARCHAR(255),
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX idx_transactions_user_created ON transactions(user_id, created_at DESC);

-- Kafka consumer idempotency deduplication table
CREATE TABLE processed_events (
    event_id VARCHAR(100) NOT NULL,
    consumer_group VARCHAR(100) NOT NULL,
    processed_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (event_id, consumer_group)
);

-- Transactional Outbox table
CREATE TABLE outbox_events (
    id UUID PRIMARY KEY NOT NULL,
    aggregate_type VARCHAR(50) NOT NULL,
    aggregate_id VARCHAR(100) NOT NULL,
    event_type VARCHAR(100) NOT NULL,
    topic VARCHAR(100) NOT NULL,
    partition_key VARCHAR(100) NOT NULL,
    payload JSONB NOT NULL,
    status VARCHAR(20) NOT NULL DEFAULT 'PENDING' CONSTRAINT chk_wallet_outbox_status CHECK (status IN ('PENDING', 'PUBLISHED', 'FAILED')),
    retry_count INT NOT NULL DEFAULT 0,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    published_at TIMESTAMPTZ
);

-- Partial index for high-throughput polling publisher query
CREATE INDEX idx_outbox_events_pending ON outbox_events(created_at ASC) WHERE status = 'PENDING';
