package com.cryptoexchange.wallet.domain;

/** Accounting classification of immutable entries in the double-entry financial ledger journal. */
public enum LedgerEntryType {
    DEPOSIT,
    WITHDRAWAL,
    HOLD_PLACE,
    HOLD_RELEASE,
    HOLD_CONSUME,
    TRADE_DEBIT,
    TRADE_CREDIT,
    FEE_DEBIT,
    FEE_CREDIT
}
