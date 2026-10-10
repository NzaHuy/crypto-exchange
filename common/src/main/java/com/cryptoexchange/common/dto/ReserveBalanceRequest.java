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
 * Request payload sent from Trading Service to Wallet Service to lock funds prior to order entry.
 *
 * @param userId ID of the user whose balance is to be reserved
 * @param orderId unique ID of the order initiating the reservation
 * @param asset asset currency to reserve (e.g. "USDT", "BTC")
 * @param amount quantity to reserve from available balance into locked balance
 */
public record ReserveBalanceRequest(
        @NotNull UUID userId,
        @NotNull UUID orderId,
        @NotNull @Valid Asset asset,
        @NotNull @Positive @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal amount) {

    /** Compact constructor enforcing non-null and positive amount invariants. */
    public ReserveBalanceRequest {
        Objects.requireNonNull(userId, "userId must not be null");
        Objects.requireNonNull(orderId, "orderId must not be null");
        Objects.requireNonNull(asset, "asset must not be null");
        Objects.requireNonNull(amount, "amount must not be null");
        if (amount.signum() <= 0) {
            throw new IllegalArgumentException("amount must be strictly positive");
        }
    }

    /** Convenience constructor accepting asset as String. */
    public ReserveBalanceRequest(UUID userId, UUID orderId, String asset, BigDecimal amount) {
        this(userId, orderId, Asset.of(asset), amount);
    }
}
