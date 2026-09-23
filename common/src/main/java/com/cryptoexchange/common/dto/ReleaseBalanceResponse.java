package com.cryptoexchange.common.dto;

import com.cryptoexchange.common.model.Asset;
import com.fasterxml.jackson.annotation.JsonFormat;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import java.math.BigDecimal;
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
