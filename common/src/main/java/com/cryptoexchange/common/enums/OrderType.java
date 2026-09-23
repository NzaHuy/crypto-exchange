package com.cryptoexchange.common.enums;

import java.math.BigDecimal;

/** Represents the execution type of an order and enforces placement constraints. */
public enum OrderType {
    LIMIT {
        @Override
        public TimeInForce validatePlacement(
                BigDecimal price, BigDecimal stopPrice, TimeInForce timeInForce) {
            if (price == null) {
                throw new IllegalArgumentException("LIMIT orders require a non-null price");
            }
            if (stopPrice != null) {
                throw new IllegalArgumentException("LIMIT orders must not specify a stopPrice");
            }
            return timeInForce == null ? TimeInForce.GTC : timeInForce;
        }
    },
    MARKET {
        @Override
        public TimeInForce validatePlacement(
                BigDecimal price, BigDecimal stopPrice, TimeInForce timeInForce) {
            if (timeInForce != null && timeInForce != TimeInForce.IOC) {
                throw new IllegalArgumentException("MARKET orders only support IOC time-in-force");
            }
            if (price != null) {
                throw new IllegalArgumentException("MARKET orders must not specify a price");
            }
            if (stopPrice != null) {
                throw new IllegalArgumentException("MARKET orders must not specify a stopPrice");
            }
            return TimeInForce.IOC;
        }
    },
    STOP_LIMIT {
        @Override
        public TimeInForce validatePlacement(
                BigDecimal price, BigDecimal stopPrice, TimeInForce timeInForce) {
            if (stopPrice == null) {
                throw new IllegalArgumentException(
                        "STOP_LIMIT orders require a non-null stopPrice");
            }
            if (price == null) {
                throw new IllegalArgumentException(
                        "STOP_LIMIT orders require a non-null limit price");
            }
            return timeInForce == null ? TimeInForce.GTC : timeInForce;
        }
    };

    /**
     * Validates pricing and time-in-force invariants for this order type during order placement.
     *
     * @param price limit price; null for MARKET orders
     * @param stopPrice trigger price; null for non-conditional orders
     * @param timeInForce requested time-in-force policy; may be null to request default
     * @return resolved {@link TimeInForce} policy
     * @throws IllegalArgumentException if pricing or time-in-force violates order type invariants
     */
    public abstract TimeInForce validatePlacement(
            BigDecimal price, BigDecimal stopPrice, TimeInForce timeInForce);
}
