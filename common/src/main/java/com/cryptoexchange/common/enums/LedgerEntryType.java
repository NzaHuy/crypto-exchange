package com.cryptoexchange.common.enums;

/** Categorization of immutable, append-only double-entry ledger records. */
public enum LedgerEntryType {
    /** External simulated crypto or fiat deposit into exchange wallet. */
    DEPOSIT,

    /** External simulated crypto or fiat withdrawal from exchange wallet. */
    WITHDRAWAL,

    /** Reservation of funds held for an open order. */
    HOLD_PLACE,

    /** Release of reserved funds when an order is cancelled, rejected, or expired. */
    HOLD_RELEASE,

    /** Consumption of reserved funds upon successful trade execution. */
    HOLD_CONSUME,

    /** Debit of base or quote asset sold in a trade. */
    TRADE_DEBIT,

    /** Credit of base or quote asset acquired in a trade. */
    TRADE_CREDIT,

    /** Deduction of maker or taker trading fee. */
    FEE_DEBIT
}
