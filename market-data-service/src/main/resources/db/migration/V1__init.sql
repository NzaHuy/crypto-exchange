-- =============================================================================
-- Market Data Service Base Migration Schema (V1__init.sql)
-- Target Database: marketdata_db (TimescaleDB)
-- =============================================================================

-- Ensure TimescaleDB extension is active
CREATE EXTENSION IF NOT EXISTS timescaledb CASCADE;

-- Trades hypertable base table
-- TimescaleDB requirement: Primary Key / Unique constraints must include partitioning column ('time')
CREATE TABLE trades (
    executed_at TIMESTAMPTZ NOT NULL,
    trade_id UUID NOT NULL,
    trade_sequence BIGINT NOT NULL,
    symbol VARCHAR(20) NOT NULL,
    price NUMERIC(24,8) NOT NULL,
    quantity NUMERIC(32,8) NOT NULL,
    quote_quantity NUMERIC(32,8) NOT NULL,
    maker_side VARCHAR(10) NOT NULL CONSTRAINT chk_md_trades_maker_side CHECK (maker_side IN ('BUY', 'SELL')),
    PRIMARY KEY (executed_at, trade_id, symbol)
);

-- Convert to 1-day chunk hypertable
SELECT create_hypertable('trades', by_range('executed_at', INTERVAL '1 day'));

-- Query index for market data symbol lookup
CREATE INDEX idx_trades_symbol_executed_at ON trades(symbol, executed_at DESC);

-- Base 1-minute OHLCV continuous aggregate view
CREATE MATERIALIZED VIEW candles_1m
WITH (timescaledb.continuous) AS
SELECT
    time_bucket('1 minute', executed_at) AS bucket,
    symbol,
    FIRST(price, executed_at) AS open,
    MAX(price) AS high,
    MIN(price) AS low,
    LAST(price, executed_at) AS close,
    SUM(quantity) AS volume,
    SUM(quote_quantity) AS quote_volume,
    COUNT(*) AS trade_count
FROM trades
GROUP BY bucket, symbol
WITH NO DATA;

-- =============================================================================
-- Continuous Aggregates Placeholders for Higher Intervals
-- (To be activated with specific refresh/retention policies in Market Data Service)
--
-- Examples:
-- CREATE MATERIALIZED VIEW candles_5m WITH (timescaledb.continuous) AS
-- SELECT time_bucket('5 minutes', executed_at) AS bucket, symbol,
--        FIRST(price, executed_at) AS open, MAX(price) AS high, MIN(price) AS low, LAST(price, executed_at) AS close,
--        SUM(quantity) AS volume, SUM(quote_quantity) AS quote_volume, COUNT(*) AS trade_count
-- FROM trades GROUP BY bucket, symbol WITH NO DATA;
--
-- CREATE MATERIALIZED VIEW candles_15m WITH (timescaledb.continuous) AS ...
-- CREATE MATERIALIZED VIEW candles_1h  WITH (timescaledb.continuous) AS ...
-- CREATE MATERIALIZED VIEW candles_4h  WITH (timescaledb.continuous) AS ...
-- CREATE MATERIALIZED VIEW candles_1d  WITH (timescaledb.continuous) AS ...
-- =============================================================================

-- Kafka consumer idempotency deduplication table
CREATE TABLE processed_events (
    event_id VARCHAR(100) NOT NULL,
    consumer_group VARCHAR(100) NOT NULL,
    processed_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (event_id, consumer_group)
);
