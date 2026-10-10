package com.cryptoexchange.common.dto;

import com.cryptoexchange.common.model.Asset;
import com.fasterxml.jackson.annotation.JsonFormat;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import java.math.BigDecimal;
import java.util.Objects;
import java.util.UUID;

/**
 * Response payload returned from Wallet Service confirming successful balance reservation.
 *
 * @param userId ID of the user whose balance was reserved
 * @param orderId ID of the order associated with this reservation
 * @param asset asset currency reserved
 * @param reservedAmount amount locked for the order
 * @param availableBalance balance remaining available for other orders or withdrawal
 */
public record ReserveBalanceResponse(
        @NotNull UUID userId,
        @NotNull UUID orderId,
        @NotNull @Valid Asset asset,
        @NotNull @PositiveOrZero @JsonFormat(shape = JsonFormat.Shape.STRING)
                BigDecimal reservedAmount,
        @NotNull @PositiveOrZero @JsonFormat(shape = JsonFormat.Shape.STRING)
                BigDecimal availableBalance) {

    /** Compact constructor enforcing non-null and non-negative amounts. */
    public ReserveBalanceResponse {
        Objects.requireNonNull(userId, "userId must not be null");
        Objects.requireNonNull(orderId, "orderId must not be null");
        Objects.requireNonNull(asset, "asset must not be null");
        Objects.requireNonNull(reservedAmount, "reservedAmount must not be null");
        Objects.requireNonNull(availableBalance, "availableBalance must not be null");
        if (reservedAmount.signum() < 0) {
            throw new IllegalArgumentException("reservedAmount must not be negative");
        }
        if (availableBalance.signum() < 0) {
            throw new IllegalArgumentException("availableBalance must not be negative");
        }
    }

    /** Convenience constructor accepting asset as String. */
    public ReserveBalanceResponse(
            UUID userId,
            UUID orderId,
            String asset,
            BigDecimal reservedAmount,
            BigDecimal availableBalance) {
        this(userId, orderId, Asset.of(asset), reservedAmount, availableBalance);
    }
}
