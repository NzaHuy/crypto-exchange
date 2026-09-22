package com.cryptoexchange.common.event;

import com.fasterxml.jackson.annotation.JsonFormat;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * Event emitted when a conditional STOP_LIMIT order crosses its trigger price and transitions to
 * LIMIT.
 *
 * @param eventId unique event identifier
 * @param timestamp event occurrence instant
 * @param traceId distributed trace identifier
 * @param orderId ID of the triggered order
 * @param userId ID of the user who owns the order
 * @param symbol trading pair symbol
 * @param stopPrice activation trigger price that was crossed
 * @param limitPrice resulting active limit price placed on the order book
 */
public record OrderTriggeredEvent(
        @NotNull UUID eventId,
        @NotNull Instant timestamp,
        String traceId,
        @NotNull UUID orderId,
        @NotNull UUID userId,
        @NotBlank String symbol,
        @NotNull @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal stopPrice,
        @NotNull @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal limitPrice)
        implements DomainEvent {}
