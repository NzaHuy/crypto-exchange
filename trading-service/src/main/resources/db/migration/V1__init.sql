-- =============================================================================
-- Trading Service Base Migration Schema (V1__init.sql)
-- Target Database: trading_db
-- =============================================================================

-- Trading Pairs configuration table
CREATE TABLE trading_pairs (
    id UUID PRIMARY KEY NOT NULL,
    symbol VARCHAR(20) NOT NULL UNIQUE,
    base_asset VARCHAR(10) NOT NULL,
    quote_asset VARCHAR(10) NOT NULL,
    status VARCHAR(20) NOT NULL DEFAULT 'TRADING' CONSTRAINT chk_trading_pairs_status CHECK (status IN ('TRADING', 'HALTED')),
    price_precision INT NOT NULL,
    quantity_precision INT NOT NULL,
    tick_size NUMERIC(24,8) NOT NULL,
    step_size NUMERIC(32,8) NOT NULL,
    min_quantity NUMERIC(32,8) NOT NULL,
    max_quantity NUMERIC(32,8),
    min_price NUMERIC(24,8),
    max_price NUMERIC(24,8),
    min_notional NUMERIC(24,8) NOT NULL,
    maker_fee_rate NUMERIC(10,6) NOT NULL DEFAULT 0.001000,
    taker_fee_rate NUMERIC(10,6) NOT NULL DEFAULT 0.001000,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);

-- Orders table
CREATE TABLE orders (
    id UUID PRIMARY KEY NOT NULL,
    client_order_id VARCHAR(100),
    user_id UUID NOT NULL,
    symbol VARCHAR(20) NOT NULL,
    side VARCHAR(10) NOT NULL CONSTRAINT chk_orders_side CHECK (side IN ('BUY', 'SELL')),
    type VARCHAR(20) NOT NULL CONSTRAINT chk_orders_type CHECK (type IN ('LIMIT', 'MARKET', 'STOP_LIMIT')),
    time_in_force VARCHAR(10) NOT NULL CONSTRAINT chk_orders_time_in_force CHECK (time_in_force IN ('GTC', 'IOC', 'FOK')),
    price NUMERIC(24,8),
    quantity NUMERIC(32,8) NOT NULL CONSTRAINT chk_orders_quantity_positive CHECK (quantity > 0),
    stop_price NUMERIC(24,8),
    status VARCHAR(20) NOT NULL CONSTRAINT chk_orders_status CHECK (status IN ('PENDING_NEW', 'NEW', 'PARTIALLY_FILLED', 'FILLED', 'CANCELLED', 'EXPIRED', 'REJECTED', 'UNTRIGGERED', 'TRIGGERED')),
    filled_quantity NUMERIC(32,8) NOT NULL DEFAULT 0,
    filled_quote_quantity NUMERIC(32,8) NOT NULL DEFAULT 0,
    avg_price NUMERIC(24,8) NOT NULL DEFAULT 0,
    total_fee NUMERIC(32,8) NOT NULL DEFAULT 0,
    fee_asset VARCHAR(10),
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);

-- Partial unique index: enforces idempotency only when client_order_id is provided
CREATE UNIQUE INDEX uq_orders_user_client_order_id ON orders(user_id, client_order_id) WHERE client_order_id IS NOT NULL;

CREATE INDEX idx_orders_user_status ON orders(user_id, status);
CREATE INDEX idx_orders_symbol_status ON orders(symbol, status);
CREATE INDEX idx_orders_user_created ON orders(user_id, created_at DESC);

-- Trades table (settled match executions)
CREATE TABLE trades (
    id UUID PRIMARY KEY NOT NULL,
    trade_sequence BIGINT NOT NULL UNIQUE,
    symbol VARCHAR(20) NOT NULL,
    buyer_order_id UUID NOT NULL,
    seller_order_id UUID NOT NULL,
    buyer_user_id UUID NOT NULL,
    seller_user_id UUID NOT NULL,
    price NUMERIC(24,8) NOT NULL,
    quantity NUMERIC(32,8) NOT NULL,
    quote_quantity NUMERIC(32,8) NOT NULL,
    buyer_fee NUMERIC(32,8) NOT NULL DEFAULT 0,
    buyer_fee_asset VARCHAR(10) NOT NULL,
    seller_fee NUMERIC(32,8) NOT NULL DEFAULT 0,
    seller_fee_asset VARCHAR(10) NOT NULL,
    maker_side VARCHAR(10) NOT NULL CONSTRAINT chk_trades_maker_side CHECK (maker_side IN ('BUY', 'SELL')),
    executed_at TIMESTAMPTZ NOT NULL
);

CREATE INDEX idx_trades_buyer_user ON trades(buyer_user_id, executed_at DESC);
CREATE INDEX idx_trades_seller_user ON trades(seller_user_id, executed_at DESC);
CREATE INDEX idx_trades_symbol_executed ON trades(symbol, executed_at DESC);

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
    status VARCHAR(20) NOT NULL DEFAULT 'PENDING' CONSTRAINT chk_trading_outbox_status CHECK (status IN ('PENDING', 'PUBLISHED', 'FAILED')),
    retry_count INT NOT NULL DEFAULT 0,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    published_at TIMESTAMPTZ
);

-- Partial index for high-throughput polling publisher query
CREATE INDEX idx_outbox_events_pending ON outbox_events(created_at ASC) WHERE status = 'PENDING';
