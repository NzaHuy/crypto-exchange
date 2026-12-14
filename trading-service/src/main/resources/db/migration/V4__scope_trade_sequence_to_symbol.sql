-- Each matching engine maintains its own trade sequence.
ALTER TABLE trades
    DROP CONSTRAINT trades_trade_sequence_key,
    ADD CONSTRAINT uq_trades_symbol_sequence UNIQUE (symbol, trade_sequence);
