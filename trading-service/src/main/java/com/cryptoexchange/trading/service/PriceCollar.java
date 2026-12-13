package com.cryptoexchange.trading.service;

import java.math.BigDecimal;
import java.util.Objects;

/**
 * Inclusive price collar bounds derived from a reference price and configured threshold.
 *
 * @param referencePrice external reference price used to compute the collar
 * @param minPrice minimum acceptable price (inclusive)
 * @param maxPrice maximum acceptable price (inclusive)
 */
public record PriceCollar(BigDecimal referencePrice, BigDecimal minPrice, BigDecimal maxPrice) {

    public PriceCollar {
        Objects.requireNonNull(referencePrice, "referencePrice must not be null");
        Objects.requireNonNull(minPrice, "minPrice must not be null");
        Objects.requireNonNull(maxPrice, "maxPrice must not be null");
    }
}
