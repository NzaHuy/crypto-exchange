package com.cryptoexchange.trading.service;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Objects;

/**
 * Immutable snapshot of an external reference price and its observation timestamp.
 *
 * @param lastPrice latest reference market price (strictly positive)
 * @param timestamp observation timestamp from the upstream market data source
 */
public record ReferencePriceSnapshot(BigDecimal lastPrice, Instant timestamp) {

    public ReferencePriceSnapshot {
        Objects.requireNonNull(lastPrice, "lastPrice must not be null");
        Objects.requireNonNull(timestamp, "timestamp must not be null");
        if (lastPrice.compareTo(BigDecimal.ZERO) <= 0) {
            throw new IllegalArgumentException("lastPrice must be positive");
        }
    }
}
