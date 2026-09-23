package com.cryptoexchange.common.enums;

/** Policy governing how long an order remains active before execution or expiration. */
public enum TimeInForce {
    /** Good-Til-Cancelled: Order remains active until explicitly cancelled or fully filled. */
    GTC,

    /**
     * Immediate-Or-Cancel: Order matches as much as possible immediately, and any unfilled portion
     * is cancelled.
     */
    IOC,

    /**
     * Fill-Or-Kill: Order must be filled entirely and immediately; otherwise, the entire order is
     * cancelled.
     */
    FOK
}
