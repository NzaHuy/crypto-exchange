package com.cryptoexchange.common.enums;

/**
 * Represents the lifecycle state of an order.
 *
 * <p>Lifecycle flow: PENDING_NEW -> NEW -> PARTIALLY_FILLED -> FILLED or CANCELLED / EXPIRED /
 * REJECTED.
 */
public enum OrderStatus {
    PENDING_NEW,
    NEW,
    PARTIALLY_FILLED,
    FILLED,
    CANCELLED,
    EXPIRED,
    REJECTED,
    UNTRIGGERED,
    TRIGGERED;

    /**
     * Checks if the order has reached a terminal (immutable) state.
     *
     * @return true if the order cannot be modified or executed further.
     */
    public boolean isTerminal() {
        return this == FILLED || this == CANCELLED || this == EXPIRED || this == REJECTED;
    }

    /**
     * Checks if the order is active (resting on the order book, stop order heap, or transitioning
     * to match).
     *
     * @return true if the order can participate in matching or be cancelled.
     */
    public boolean isActive() {
        return this == NEW || this == PARTIALLY_FILLED || this == UNTRIGGERED || this == TRIGGERED;
    }
}
