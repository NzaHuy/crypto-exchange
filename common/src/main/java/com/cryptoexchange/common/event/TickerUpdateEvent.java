package com.cryptoexchange.common.event;

import com.cryptoexchange.common.model.Symbol;
import com.fasterxml.jackson.annotation.JsonFormat;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * Real-time 24-hour ticker statistics update emitted to Kafka topic {@code marketdata.ticks}.
 *
 * @param eventId unique event identifier
 * @param timestamp event occurrence instant
 * @param traceId distributed trace identifier
 * @param symbol trading pair symbol (e.g. BTC_USDT)
 * @param lastPrice latest matched trade price
 * @param priceChange price change in quote asset over last 24 hours
 * @param priceChangePercent percentage price change over last 24 hours
 * @param highPrice 24h rolling high price
 * @param lowPrice 24h rolling low price
 * @param volume 24h rolling base asset volume
 * @param quoteVolume 24h rolling quote asset volume
 */
public record TickerUpdateEvent(
        @NotNull UUID eventId,
        @NotNull Instant timestamp,
        String traceId,
        @NotNull @Valid Symbol symbol,
        @NotNull @Positive @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal lastPrice,
        @NotNull @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal priceChange,
        @NotNull @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal priceChangePercent,
        @NotNull @Positive @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal highPrice,
        @NotNull @Positive @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal lowPrice,
        @NotNull @PositiveOrZero @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal volume,
        @NotNull @PositiveOrZero @JsonFormat(shape = JsonFormat.Shape.STRING)
                BigDecimal quoteVolume)
        implements DomainEvent {

    /** Convenience constructor accepting symbol as String. */
    public TickerUpdateEvent(
            UUID eventId,
            Instant timestamp,
            String traceId,
            String symbol,
            BigDecimal lastPrice,
            BigDecimal priceChange,
            BigDecimal priceChangePercent,
            BigDecimal highPrice,
            BigDecimal lowPrice,
            BigDecimal volume,
            BigDecimal quoteVolume) {
        this(
                eventId,
                timestamp,
                traceId,
                Symbol.of(symbol),
                lastPrice,
                priceChange,
                priceChangePercent,
                highPrice,
                lowPrice,
                volume,
                quoteVolume);
    }
}
