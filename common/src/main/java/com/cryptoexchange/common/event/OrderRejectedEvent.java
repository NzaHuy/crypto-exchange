package com.cryptoexchange.common.event;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.time.Instant;
import java.util.UUID;

/**
 * Event emitted when an order fails engine validation or market protection rules (e.g. circuit
 * breaker).
 *
 * @param eventId unique event identifier
 * @param timestamp event occurrence instant
 * @param traceId distributed trace identifier
 * @param orderId ID of the rejected order
 * @param userId ID of the user who placed the order
 * @param symbol trading pair symbol
 * @param reasonCode programmatic error code (e.g. CIRCUIT_BREAKER_TRIGGERED)
 * @param reasonMessage descriptive explanation of rejection
 */
public record OrderRejectedEvent(
        @NotNull UUID eventId,
        @NotNull Instant timestamp,
        String traceId,
        @NotNull UUID orderId,
        @NotNull UUID userId,
        @NotBlank String symbol,
        @NotBlank String reasonCode,
        String reasonMessage)
        implements DomainEvent {}
