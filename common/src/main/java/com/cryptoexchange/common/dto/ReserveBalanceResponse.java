package com.cryptoexchange.common.dto;

import com.cryptoexchange.common.model.Asset;
import com.fasterxml.jackson.annotation.JsonFormat;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import java.math.BigDecimal;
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
