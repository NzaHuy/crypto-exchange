-- Tracks the part of each reservation spent or released by trades. A recorded terminal fill
-- quantity lets the two Kafka topics arrive in either order.
CREATE TABLE order_settlements (
    order_id UUID PRIMARY KEY,
    filled_quantity NUMERIC(32,8) NOT NULL CHECK (filled_quantity >= 0),
    hold_debited NUMERIC(32,8) NOT NULL CHECK (hold_debited >= 0),
    terminal_quantity NUMERIC(32,8) CHECK (terminal_quantity >= filled_quantity),
    legacy_termination_pending BOOLEAN NOT NULL DEFAULT FALSE
);

ALTER TABLE ledger_entries DROP CONSTRAINT chk_ledger_entries_type;
ALTER TABLE ledger_entries ADD CONSTRAINT chk_ledger_entries_type CHECK (entry_type IN (
    'DEPOSIT', 'WITHDRAWAL', 'HOLD_PLACE', 'HOLD_RELEASE',
    'HOLD_CONSUME', 'TRADE_DEBIT', 'TRADE_CREDIT', 'FEE_DEBIT', 'FEE_CREDIT'
));

-- The internal release API may already have released part of the hold.
CREATE UNIQUE INDEX uq_ledger_entries_settlement_release_order
    ON ledger_entries(source_type, source_id)
    WHERE entry_type = 'HOLD_RELEASE' AND source_type = 'ORDER_SETTLEMENT';
