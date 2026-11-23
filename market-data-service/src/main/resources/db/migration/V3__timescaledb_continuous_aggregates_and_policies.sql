-- =============================================================================
-- Market Data Service Continuous Aggregates Migration (V3__timescaledb_continuous_aggregates_and_policies.sql)
-- Target Database: marketdata_db (TimescaleDB)
--
-- Provisions Continuous Aggregates for higher timeframes (5m, 15m, 1h, 4h, 1d)
-- directly aggregating from the raw 'trades' hypertable, creates symbol+bucket
-- compound indexes for fast pair filtering, enables Real-Time Aggregation, and
-- configures automated background refresh policies for all 6 continuous aggregates.
-- =============================================================================

-- -----------------------------------------------------------------------------
-- 1. Continuous Aggregates for Higher Intervals
--    Explicitly enables Real-Time Aggregation (timescaledb.materialized_only = false)
-- -----------------------------------------------------------------------------

-- 5-minute OHLCV continuous aggregate view
CREATE MATERIALIZED VIEW IF NOT EXISTS candles_5m
WITH (timescaledb.continuous, timescaledb.materialized_only = false) AS
SELECT
    time_bucket('5 minutes', executed_at) AS bucket,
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

-- 15-minute OHLCV continuous aggregate view
CREATE MATERIALIZED VIEW IF NOT EXISTS candles_15m
WITH (timescaledb.continuous, timescaledb.materialized_only = false) AS
SELECT
    time_bucket('15 minutes', executed_at) AS bucket,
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

-- 1-hour OHLCV continuous aggregate view
CREATE MATERIALIZED VIEW IF NOT EXISTS candles_1h
WITH (timescaledb.continuous, timescaledb.materialized_only = false) AS
SELECT
    time_bucket('1 hour', executed_at) AS bucket,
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

-- 4-hour OHLCV continuous aggregate view
CREATE MATERIALIZED VIEW IF NOT EXISTS candles_4h
WITH (timescaledb.continuous, timescaledb.materialized_only = false) AS
SELECT
    time_bucket('4 hours', executed_at) AS bucket,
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

-- 1-day OHLCV continuous aggregate view
CREATE MATERIALIZED VIEW IF NOT EXISTS candles_1d
WITH (timescaledb.continuous, timescaledb.materialized_only = false) AS
SELECT
    time_bucket('1 day', executed_at) AS bucket,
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

-- -----------------------------------------------------------------------------
-- 2. Explicitly Enable Real-Time Aggregation on All Views
--    (Starting in TimescaleDB 2.13+, materialized_only defaults to true)
-- -----------------------------------------------------------------------------

ALTER MATERIALIZED VIEW candles_1m SET (timescaledb.materialized_only = false);
ALTER MATERIALIZED VIEW candles_5m SET (timescaledb.materialized_only = false);
ALTER MATERIALIZED VIEW candles_15m SET (timescaledb.materialized_only = false);
ALTER MATERIALIZED VIEW candles_1h SET (timescaledb.materialized_only = false);
ALTER MATERIALIZED VIEW candles_4h SET (timescaledb.materialized_only = false);
ALTER MATERIALIZED VIEW candles_1d SET (timescaledb.materialized_only = false);

-- -----------------------------------------------------------------------------
-- 3. Compound Indexes on Continuous Aggregates
--    Enables sub-millisecond queries filtering by symbol and ordered by bucket
-- -----------------------------------------------------------------------------

CREATE INDEX IF NOT EXISTS idx_candles_1m_symbol_bucket ON candles_1m(symbol, bucket DESC);
CREATE INDEX IF NOT EXISTS idx_candles_5m_symbol_bucket ON candles_5m(symbol, bucket DESC);
CREATE INDEX IF NOT EXISTS idx_candles_15m_symbol_bucket ON candles_15m(symbol, bucket DESC);
CREATE INDEX IF NOT EXISTS idx_candles_1h_symbol_bucket ON candles_1h(symbol, bucket DESC);
CREATE INDEX IF NOT EXISTS idx_candles_4h_symbol_bucket ON candles_4h(symbol, bucket DESC);
CREATE INDEX IF NOT EXISTS idx_candles_1d_symbol_bucket ON candles_1d(symbol, bucket DESC);

-- -----------------------------------------------------------------------------
-- 4. Automated Continuous Aggregate Refresh Policies
--    Sets end_offset to prevent materializing unclosed candles, leaving the
--    currently forming candle to TimescaleDB Real-Time Aggregation
-- -----------------------------------------------------------------------------

SELECT add_continuous_aggregate_policy(
    'candles_1m',
    start_offset => INTERVAL '2 hours',
    end_offset => INTERVAL '1 minute',
    schedule_interval => INTERVAL '1 minute',
    if_not_exists => true
);

SELECT add_continuous_aggregate_policy(
    'candles_5m',
    start_offset => INTERVAL '6 hours',
    end_offset => INTERVAL '5 minutes',
    schedule_interval => INTERVAL '5 minutes',
    if_not_exists => true
);

SELECT add_continuous_aggregate_policy(
    'candles_15m',
    start_offset => INTERVAL '12 hours',
    end_offset => INTERVAL '15 minutes',
    schedule_interval => INTERVAL '15 minutes',
    if_not_exists => true
);

SELECT add_continuous_aggregate_policy(
    'candles_1h',
    start_offset => INTERVAL '2 days',
    end_offset => INTERVAL '1 hour',
    schedule_interval => INTERVAL '30 minutes',
    if_not_exists => true
);

SELECT add_continuous_aggregate_policy(
    'candles_4h',
    start_offset => INTERVAL '7 days',
    end_offset => INTERVAL '4 hours',
    schedule_interval => INTERVAL '1 hour',
    if_not_exists => true
);

SELECT add_continuous_aggregate_policy(
    'candles_1d',
    start_offset => INTERVAL '30 days',
    end_offset => INTERVAL '1 day',
    schedule_interval => INTERVAL '6 hours',
    if_not_exists => true
);
