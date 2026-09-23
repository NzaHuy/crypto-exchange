package com.cryptoexchange.common.command;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.time.Instant;
import java.util.UUID;

/**
 * Command to cancel an existing resting order on the matching engine.
 *
 * @param commandId unique identifier of this command for deduplication
 * @param timestamp creation timestamp of the command
 * @param traceId distributed tracing identifier
 * @param orderId ID of the order to cancel
 * @param userId ID of the user requesting cancellation
 * @param symbol trading pair symbol
 */
public record CancelOrderCommand(
        @NotNull UUID commandId,
        @NotNull Instant timestamp,
        String traceId,
        @NotNull UUID orderId,
        @NotNull UUID userId,
        @NotBlank String symbol)
        implements OrderCommand {}
