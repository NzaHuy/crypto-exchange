package com.cryptoexchange.common.dto;

import com.cryptoexchange.common.model.Asset;
import com.fasterxml.jackson.annotation.JsonFormat;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import java.math.BigDecimal;
import java.util.Objects;
import java.util.UUID;

/**
 * Request payload sent to Wallet Service to release previously reserved funds (e.g. order cancel).
 *
 * @param userId ID of the user whose balance is to be released
 * @param orderId ID of the order being cancelled or expired
 * @param asset asset currency to release from locked to available
 * @param amount quantity to release
 */
public record ReleaseBalanceRequest(
        @NotNull UUID userId,
        @NotNull UUID orderId,
        @NotNull @Valid Asset asset,
        @NotNull @Positive @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal amount) {

    /** Compact constructor enforcing non-null and positive amount invariants. */
    public ReleaseBalanceRequest {
        Objects.requireNonNull(userId, "userId must not be null");
        Objects.requireNonNull(orderId, "orderId must not be null");
        Objects.requireNonNull(asset, "asset must not be null");
        Objects.requireNonNull(amount, "amount must not be null");
        if (amount.signum() <= 0) {
            throw new IllegalArgumentException("amount must be strictly positive");
        }
    }

    /** Convenience constructor accepting asset as String. */
    public ReleaseBalanceRequest(UUID userId, UUID orderId, String asset, BigDecimal amount) {
        this(userId, orderId, Asset.of(asset), amount);
    }
}
