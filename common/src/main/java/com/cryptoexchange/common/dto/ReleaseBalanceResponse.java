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
 * Response payload returned from Wallet Service confirming successful balance release.
 *
 * @param userId ID of the user whose balance was released
 * @param orderId ID of the order whose reservation was released
 * @param asset asset currency released
 * @param releasedAmount quantity released from locked back into available
 * @param availableBalance updated available balance snapshot after release
 */
public record ReleaseBalanceResponse(
        @NotNull UUID userId,
        @NotNull UUID orderId,
        @NotNull @Valid Asset asset,
        @NotNull @PositiveOrZero @JsonFormat(shape = JsonFormat.Shape.STRING)
                BigDecimal releasedAmount,
        @NotNull @PositiveOrZero @JsonFormat(shape = JsonFormat.Shape.STRING)
                BigDecimal availableBalance) {

    /** Compact constructor enforcing non-null and non-negative amounts. */
    public ReleaseBalanceResponse {
        Objects.requireNonNull(userId, "userId must not be null");
        Objects.requireNonNull(orderId, "orderId must not be null");
        Objects.requireNonNull(asset, "asset must not be null");
        Objects.requireNonNull(releasedAmount, "releasedAmount must not be null");
        Objects.requireNonNull(availableBalance, "availableBalance must not be null");
        if (releasedAmount.signum() < 0) {
            throw new IllegalArgumentException("releasedAmount must not be negative");
        }
        if (availableBalance.signum() < 0) {
            throw new IllegalArgumentException("availableBalance must not be negative");
        }
    }

    /** Convenience constructor accepting asset as String. */
    public ReleaseBalanceResponse(
            UUID userId,
            UUID orderId,
            String asset,
            BigDecimal releasedAmount,
            BigDecimal availableBalance) {
        this(userId, orderId, Asset.of(asset), releasedAmount, availableBalance);
    }
}
