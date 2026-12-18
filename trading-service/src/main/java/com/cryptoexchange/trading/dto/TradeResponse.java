package com.cryptoexchange.trading.dto;

import com.cryptoexchange.common.enums.OrderSide;
import com.cryptoexchange.trading.domain.TradeEntity;
import com.fasterxml.jackson.annotation.JsonFormat;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/** A single trade execution from the authenticated participant's perspective. */
public record TradeResponse(
        UUID tradeId,
        UUID orderId,
        String symbol,
        Instant executedAt,
        OrderSide side,
        boolean isMaker,
        @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal price,
        @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal quantity,
        @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal quoteQuantity,
        @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal fee,
        String feeAsset) {

    public static TradeResponse from(TradeEntity trade, UUID userId) {
        TradeEntity.Participant buyer = trade.buyer();
        TradeEntity.Participant seller = trade.seller();
        boolean isBuyer = userId.equals(buyer.userId());
        boolean isSeller = userId.equals(seller.userId());
        if (isBuyer == isSeller) {
            throw new IllegalStateException(
                    "Expected exactly one participant for trade " + trade.getId());
        }
        OrderSide side = isBuyer ? OrderSide.BUY : OrderSide.SELL;
        TradeEntity.Participant participant = isBuyer ? buyer : seller;
        return new TradeResponse(
                trade.getId(),
                participant.orderId(),
                trade.getSymbol(),
                trade.getExecutedAt(),
                side,
                side == trade.getMakerSide(),
                trade.getPrice(),
                trade.getQuantity(),
                trade.getQuoteQuantity(),
                participant.fee(),
                participant.feeAsset());
    }
}
