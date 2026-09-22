package com.cryptoexchange.common.event;

import com.fasterxml.jackson.annotation.JsonFormat;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * Event emitted when a resting order is cancelled by user request or administrative action.
 *
 * @param eventId unique event identifier
 * @param timestamp event occurrence instant
 * @param traceId distributed trace identifier
 * @param orderId ID of the cancelled order
 * @param userId ID of the user who owns the order
 * @param symbol trading pair symbol
 * @param unfilledQuantity remaining unfilled quantity to be released in wallet
 * @param reason human-readable reason for cancellation
 */
public record OrderCancelledEvent(
        @NotNull UUID eventId,
        @NotNull Instant timestamp,
        String traceId,
        @NotNull UUID orderId,
        @NotNull UUID userId,
        @NotBlank String symbol,
        @NotNull @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal unfilledQuantity,
        String reason)
        implements DomainEvent {}
