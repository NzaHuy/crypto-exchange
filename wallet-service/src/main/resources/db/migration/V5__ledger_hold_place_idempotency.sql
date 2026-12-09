-- Enforce order-scoped idempotency for pre-trade balance reservations (HOLD_PLACE)
CREATE UNIQUE INDEX uq_ledger_entries_hold_place_order
    ON ledger_entries(source_type, source_id)
    WHERE entry_type = 'HOLD_PLACE' AND source_type = 'ORDER';
