package com.cryptoexchange.common.event;

import com.cryptoexchange.common.model.Symbol;
import com.fasterxml.jackson.annotation.JsonFormat;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/** Partial order book snapshot emitted to {@code marketdata.ticks}, with levels in book order. */
public record DepthUpdateEvent(
        UUID eventId,
        Instant timestamp,
        String traceId,
        Symbol symbol,
        long lastUpdateId,
        List<Level> bids,
        List<Level> asks)
        implements DomainEvent {

    public DepthUpdateEvent {
        Objects.requireNonNull(eventId, "eventId must not be null");
        Objects.requireNonNull(timestamp, "timestamp must not be null");
        Objects.requireNonNull(symbol, "symbol must not be null");
        if (lastUpdateId <= 0) {
            throw new IllegalArgumentException("lastUpdateId must be positive");
        }
        bids = List.copyOf(bids);
        asks = List.copyOf(asks);
    }

    public record Level(
            @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal price,
            @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal quantity) {

        public Level {
            Objects.requireNonNull(price, "price must not be null");
            Objects.requireNonNull(quantity, "quantity must not be null");
            if (price.signum() <= 0 || quantity.signum() < 0) {
                throw new IllegalArgumentException(
                        "Level requires a positive price and nonnegative quantity");
            }
        }
    }
}
