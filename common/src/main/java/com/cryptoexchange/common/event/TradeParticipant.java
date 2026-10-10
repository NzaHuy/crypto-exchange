package com.cryptoexchange.common.event;

import com.cryptoexchange.common.enums.OrderSide;
import com.cryptoexchange.common.enums.OrderStatus;
import com.cryptoexchange.common.model.Asset;
import com.fasterxml.jackson.annotation.JsonFormat;
import com.fasterxml.jackson.annotation.JsonIgnore;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import java.math.BigDecimal;
import java.util.Objects;
import java.util.UUID;

/**
 * Execution snapshot of one side (maker or taker) in a matched trade.
 *
 * <p>Carries all state necessary for Wallet settlement and Trading DB synchronization without
 * secondary database lookups.
 *
 * @param orderId ID of the participating order
 * @param userId ID of the order owner
 * @param side BUY or SELL
 * @param fee transaction fee assessed on this participant
 * @param feeAsset asset currency in which fee is charged
 * @param status updated order lifecycle status (typically PARTIALLY_FILLED or FILLED)
 * @param cumulativeFilledQuantity total volume of the order filled to date including this match
 * @param orderPrice original limit/worst-case price of the participating order; null for pure
 *     market
 * @param releasedQuoteAmount excess quote hold released on this match or terminal fill; null if
 *     none
 */
public record TradeParticipant(
        @NotNull UUID orderId,
        @NotNull UUID userId,
        @NotNull OrderSide side,
        @NotNull @PositiveOrZero @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal fee,
        @NotNull @Valid Asset feeAsset,
        @NotNull OrderStatus status,
        @NotNull @PositiveOrZero @JsonFormat(shape = JsonFormat.Shape.STRING)
                BigDecimal cumulativeFilledQuantity,
        @Positive @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal orderPrice,
        @PositiveOrZero @JsonFormat(shape = JsonFormat.Shape.STRING)
                BigDecimal releasedQuoteAmount) {

    /** Compact constructor enforcing non-null and arithmetic invariants. */
    public TradeParticipant {
        Objects.requireNonNull(orderId, "orderId must not be null");
        Objects.requireNonNull(userId, "userId must not be null");
        Objects.requireNonNull(side, "side must not be null");
        Objects.requireNonNull(fee, "fee must not be null");
        Objects.requireNonNull(feeAsset, "feeAsset must not be null");
        Objects.requireNonNull(status, "status must not be null");
        Objects.requireNonNull(
                cumulativeFilledQuantity, "cumulativeFilledQuantity must not be null");

        if (fee.signum() < 0) {
            throw new IllegalArgumentException("fee must not be negative");
        }
        if (cumulativeFilledQuantity.signum() < 0) {
            throw new IllegalArgumentException("cumulativeFilledQuantity must not be negative");
        }
        if (orderPrice != null && orderPrice.signum() <= 0) {
            throw new IllegalArgumentException(
                    "orderPrice must be strictly positive when specified");
        }
        if (releasedQuoteAmount != null && releasedQuoteAmount.signum() < 0) {
            throw new IllegalArgumentException(
                    "releasedQuoteAmount must not be negative when specified");
        }
    }

    /** Convenience constructor accepting feeAsset as String. */
    public TradeParticipant(
            UUID orderId,
            UUID userId,
            OrderSide side,
            BigDecimal fee,
            String feeAsset,
            OrderStatus status,
            BigDecimal cumulativeFilledQuantity,
            BigDecimal orderPrice,
            BigDecimal releasedQuoteAmount) {
        this(
                orderId,
                userId,
                side,
                fee,
                Asset.of(feeAsset),
                status,
                cumulativeFilledQuantity,
                orderPrice,
                releasedQuoteAmount);
    }

    /**
     * Checks if this participant was on the BUY side of the trade.
     *
     * @return true if side is BUY
     */
    @JsonIgnore
    public boolean isBuy() {
        return side == OrderSide.BUY;
    }

    /**
     * Checks if this participant was on the SELL side of the trade.
     *
     * @return true if side is SELL
     */
    @JsonIgnore
    public boolean isSell() {
        return side == OrderSide.SELL;
    }
}
