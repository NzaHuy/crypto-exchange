package com.cryptoexchange.common.event;

import com.fasterxml.jackson.annotation.JsonFormat;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * Event emitted when an order expires due to time-in-force policies (e.g. IOC/FOK unfilled
 * portion).
 *
 * @param eventId unique event identifier
 * @param timestamp event occurrence instant
 * @param traceId distributed trace identifier
 * @param orderId ID of the expired order
 * @param userId ID of the user who owns the order
 * @param symbol trading pair symbol
 * @param unfilledQuantity remaining unfilled quantity to be released in wallet
 */
public record OrderExpiredEvent(
        @NotNull UUID eventId,
        @NotNull Instant timestamp,
        String traceId,
        @NotNull UUID orderId,
        @NotNull UUID userId,
        @NotBlank String symbol,
        @NotNull @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal unfilledQuantity)
        implements DomainEvent {}
