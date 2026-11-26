package com.cryptoexchange.common.enums;

/** Standard reasons for an order being cancelled by the user, matching engine, or risk controls. */
public enum CancellationReason {
    /** Order explicitly cancelled upon user request. */
    USER_REQUESTED,

    /** Cancelled by exchange circuit breaker or reference price protection bounds. */
    CIRCUIT_BREAKER,

    /** Cancelled by administrative action or risk engine intervention. */
    ADMIN_ACTION,

    /** Cancelled due to scheduled maintenance or trading market halt. */
    MARKET_HALTED,

    /** Cancelled by matching engine Self-Trade Prevention policy (CANCEL_MAKER). */
    SELF_TRADE_PREVENTION
}
