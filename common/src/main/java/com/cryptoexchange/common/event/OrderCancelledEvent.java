package com.cryptoexchange.common.event;

import com.cryptoexchange.common.enums.OrderSide;
import com.fasterxml.jackson.annotation.JsonFormat;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * Event emitted when a resting order is cancelled by user request or administrative action.
 *
 * <p>Contains side, price, and unfilled quantity to enable zero-lookup fund release in Wallet
 * Service.
 *
 * @param eventId unique event identifier
 * @param timestamp event occurrence instant
 * @param traceId distributed trace identifier
 * @param orderId ID of the cancelled order
 * @param userId ID of the user who owns the order
 * @param symbol trading pair symbol
 * @param side BUY or SELL
 * @param price order price
 * @param remainingQuantity remaining unfilled quantity to be released in wallet
 * @param reason human-readable reason for cancellation
 */
public record OrderCancelledEvent(
        @NotNull UUID eventId,
        @NotNull Instant timestamp,
        String traceId,
        @NotNull UUID orderId,
        @NotNull UUID userId,
        @NotBlank String symbol,
        @NotNull OrderSide side,
        @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal price,
        @NotNull @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal remainingQuantity,
        String reason)
        implements DomainEvent {}
