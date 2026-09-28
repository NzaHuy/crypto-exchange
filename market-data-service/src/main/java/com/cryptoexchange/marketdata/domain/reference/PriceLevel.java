package com.cryptoexchange.marketdata.domain.reference;

import java.math.BigDecimal;
import java.util.Objects;

/** Represents a price and quantity level in an order book depth snapshot. */
public record PriceLevel(BigDecimal price, BigDecimal quantity) {

    public PriceLevel {
        Objects.requireNonNull(price, "price must not be null");
        Objects.requireNonNull(quantity, "quantity must not be null");
    }
}
