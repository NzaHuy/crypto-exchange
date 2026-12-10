-- Enforce order-scoped idempotency for post-termination balance releases (HOLD_RELEASE)
CREATE UNIQUE INDEX uq_ledger_entries_hold_release_order
    ON ledger_entries(source_type, source_id)
    WHERE entry_type = 'HOLD_RELEASE' AND source_type = 'ORDER';
