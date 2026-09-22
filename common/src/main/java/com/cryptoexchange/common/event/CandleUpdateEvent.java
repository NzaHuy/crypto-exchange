package com.cryptoexchange.common.event;

import com.cryptoexchange.common.enums.CandleInterval;
import com.fasterxml.jackson.annotation.JsonFormat;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * Real-time candlestick (OHLCV) bar update emitted to Kafka topic {@code marketdata.ticks}.
 *
 * @param eventId unique event identifier
 * @param timestamp event occurrence instant
 * @param traceId distributed trace identifier
 * @param symbol trading pair symbol (e.g. BTC_USDT)
 * @param interval candlestick time window (e.g. 1m, 5m, 15m, 1h, 4h, 1d)
 * @param openTime bucket start time (UTC)
 * @param closeTime bucket close time (UTC)
 * @param open opening price of the interval
 * @param high highest price of the interval
 * @param low lowest price of the interval
 * @param close closing (latest) price of the interval
 * @param volume trading volume during interval in base asset
 * @param isClosed true if this OHLCV bar is finalized/closed; false if currently forming
 */
public record CandleUpdateEvent(
        @NotNull UUID eventId,
        @NotNull Instant timestamp,
        String traceId,
        @NotBlank String symbol,
        @NotNull CandleInterval interval,
        @NotNull Instant openTime,
        @NotNull Instant closeTime,
        @NotNull @Positive @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal open,
        @NotNull @Positive @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal high,
        @NotNull @Positive @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal low,
        @NotNull @Positive @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal close,
        @NotNull @PositiveOrZero @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal volume,
        boolean isClosed)
        implements DomainEvent {}
