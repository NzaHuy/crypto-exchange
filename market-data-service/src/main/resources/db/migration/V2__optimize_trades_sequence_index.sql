-- =============================================================================
-- Market Data Service Optimization Migration (V2__optimize_trades_sequence_index.sql)
-- Target Database: marketdata_db (TimescaleDB)
--
-- Creates compound index (symbol, executed_at DESC, trade_sequence DESC) to
-- allow TimescaleDB / PostgreSQL to satisfy public trades query ORDER BY
-- executed_at DESC, trade_sequence DESC LIMIT ? via pure Index Scan without
-- in-memory sorting overhead under high trade ingestion concurrency.
-- =============================================================================

CREATE INDEX IF NOT EXISTS idx_trades_symbol_executed_at_seq
ON trades(symbol, executed_at DESC, trade_sequence DESC);
