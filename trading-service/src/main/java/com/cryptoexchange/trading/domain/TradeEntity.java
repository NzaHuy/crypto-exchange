package com.cryptoexchange.trading.domain;

import com.cryptoexchange.common.enums.OrderSide;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import org.hibernate.annotations.Immutable;

/** Read-only mapping of a recorded trade execution. */
@Entity
@Immutable
@Table(name = "trades")
public class TradeEntity {

    @Id private UUID id;

    private String symbol;

    @Column(name = "buyer_order_id")
    private UUID buyerOrderId;

    @Column(name = "seller_order_id")
    private UUID sellerOrderId;

    @Column(name = "buyer_user_id")
    private UUID buyerUserId;

    @Column(name = "seller_user_id")
    private UUID sellerUserId;

    private BigDecimal price;
    private BigDecimal quantity;

    @Column(name = "quote_quantity")
    private BigDecimal quoteQuantity;

    @Column(name = "buyer_fee")
    private BigDecimal buyerFee;

    @Column(name = "buyer_fee_asset")
    private String buyerFeeAsset;

    @Column(name = "seller_fee")
    private BigDecimal sellerFee;

    @Column(name = "seller_fee_asset")
    private String sellerFeeAsset;

    @Enumerated(EnumType.STRING)
    @Column(name = "maker_side")
    private OrderSide makerSide;

    @Column(name = "executed_at")
    private Instant executedAt;

    protected TradeEntity() {}

    public UUID getId() {
        return id;
    }

    public String getSymbol() {
        return symbol;
    }

    public BigDecimal getPrice() {
        return price;
    }

    public BigDecimal getQuantity() {
        return quantity;
    }

    public BigDecimal getQuoteQuantity() {
        return quoteQuantity;
    }

    public Instant getExecutedAt() {
        return executedAt;
    }

    public OrderSide getMakerSide() {
        return makerSide;
    }

    public Participant buyer() {
        return new Participant(buyerUserId, buyerOrderId, buyerFee, buyerFeeAsset);
    }

    public Participant seller() {
        return new Participant(sellerUserId, sellerOrderId, sellerFee, sellerFeeAsset);
    }

    public record Participant(UUID userId, UUID orderId, BigDecimal fee, String feeAsset) {}
}
