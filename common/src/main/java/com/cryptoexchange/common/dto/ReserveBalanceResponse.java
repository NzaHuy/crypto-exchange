package com.cryptoexchange.common.dto;

import com.fasterxml.jackson.annotation.JsonFormat;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import java.math.BigDecimal;
import java.util.UUID;

/**
 * Response payload returned from Wallet Service confirming successful balance reservation.
 *
 * @param reservationId unique identifier of the reservation record
 * @param userId ID of the user whose balance was reserved
 * @param orderId ID of the order associated with this reservation
 * @param asset asset currency reserved
 * @param reservedAmount amount locked for the order
 * @param remainingAvailable balance remaining available for other orders or withdrawal
 */
public record ReserveBalanceResponse(
        @NotNull UUID reservationId,
        @NotNull UUID userId,
        @NotNull UUID orderId,
        @NotBlank String asset,
        @NotNull @PositiveOrZero @JsonFormat(shape = JsonFormat.Shape.STRING)
                BigDecimal reservedAmount,
        @NotNull @PositiveOrZero @JsonFormat(shape = JsonFormat.Shape.STRING)
                BigDecimal remainingAvailable) {}
