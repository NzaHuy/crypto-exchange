package com.cryptoexchange.marketdata.seeder.model;

import com.cryptoexchange.common.enums.OrderSide;
import com.cryptoexchange.common.model.Symbol;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Immutable representation of a synthetic trade decomposed from historical candlestick data for
 * persistence in TimescaleDB trades hypertable.
 */
public record SyntheticTrade(
        Instant executedAt,
        UUID tradeId,
        long tradeSequence,
        Symbol symbol,
        BigDecimal price,
        BigDecimal quantity,
        BigDecimal quoteQuantity,
        OrderSide makerSide) {

    public SyntheticTrade {
        Objects.requireNonNull(executedAt, "executedAt must not be null");
        Objects.requireNonNull(tradeId, "tradeId must not be null");
        Objects.requireNonNull(symbol, "symbol must not be null");
        Objects.requireNonNull(price, "price must not be null");
        Objects.requireNonNull(quantity, "quantity must not be null");
        Objects.requireNonNull(quoteQuantity, "quoteQuantity must not be null");
        Objects.requireNonNull(makerSide, "makerSide must not be null");

        if (price.compareTo(BigDecimal.ZERO) <= 0) {
            throw new IllegalArgumentException("price must be positive");
        }
        if (quantity.compareTo(BigDecimal.ZERO) < 0) {
            throw new IllegalArgumentException("quantity cannot be negative");
        }
        if (quoteQuantity.compareTo(BigDecimal.ZERO) < 0) {
            throw new IllegalArgumentException("quoteQuantity cannot be negative");
        }
    }
}
