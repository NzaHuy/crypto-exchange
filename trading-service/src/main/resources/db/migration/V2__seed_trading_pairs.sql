-- =============================================================================
-- Trading Service Seed Migration (V2__seed_trading_pairs.sql)
-- Target Database: trading_db
-- Description: Seed initial active spot trading pairs (BTC_USDT, ETH_USDT, SOL_USDT)
-- =============================================================================

INSERT INTO trading_pairs (
    id,
    symbol,
    base_asset,
    quote_asset,
    status,
    price_precision,
    quantity_precision,
    tick_size,
    step_size,
    min_quantity,
    max_quantity,
    min_price,
    max_price,
    min_notional,
    maker_fee_rate,
    taker_fee_rate,
    created_at,
    updated_at
) VALUES
(
    '01930000-0000-7000-8000-000000000001',
    'BTC_USDT',
    'BTC',
    'USDT',
    'TRADING',
    2,
    5,
    0.01000000,
    0.00001000,
    0.00001000,
    100.00000000,
    1000.00000000,
    1000000.00000000,
    5.00000000,
    0.001000,
    0.001000,
    CURRENT_TIMESTAMP,
    CURRENT_TIMESTAMP
),
(
    '01930000-0000-7000-8000-000000000002',
    'ETH_USDT',
    'ETH',
    'USDT',
    'TRADING',
    2,
    4,
    0.01000000,
    0.00010000,
    0.00010000,
    1000.00000000,
    100.00000000,
    100000.00000000,
    5.00000000,
    0.001000,
    0.001000,
    CURRENT_TIMESTAMP,
    CURRENT_TIMESTAMP
),
(
    '01930000-0000-7000-8000-000000000003',
    'SOL_USDT',
    'SOL',
    'USDT',
    'TRADING',
    2,
    3,
    0.01000000,
    0.00100000,
    0.00100000,
    10000.00000000,
    1.00000000,
    10000.00000000,
    5.00000000,
    0.001000,
    0.001000,
    CURRENT_TIMESTAMP,
    CURRENT_TIMESTAMP
)
ON CONFLICT (symbol) DO NOTHING;
