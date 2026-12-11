package com.cryptoexchange.trading.domain;

import com.cryptoexchange.common.enums.OrderSide;
import com.cryptoexchange.common.enums.OrderStatus;
import com.cryptoexchange.common.enums.OrderType;
import com.cryptoexchange.common.enums.TimeInForce;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EntityListeners;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import org.springframework.data.annotation.CreatedDate;
import org.springframework.data.annotation.LastModifiedDate;
import org.springframework.data.jpa.domain.support.AuditingEntityListener;

/** JPA entity representing a persisted spot trading order in the orders table. */
@Entity
@Table(name = "orders")
@EntityListeners(AuditingEntityListener.class)
public class OrderEntity {

    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "client_order_id", length = 100)
    private String clientOrderId;

    @Column(name = "user_id", nullable = false, updatable = false)
    private UUID userId;

    @Column(name = "symbol", nullable = false, length = 20, updatable = false)
    private String symbol;

    @Enumerated(EnumType.STRING)
    @Column(name = "side", nullable = false, length = 10, updatable = false)
    private OrderSide side;

    @Enumerated(EnumType.STRING)
    @Column(name = "type", nullable = false, length = 20, updatable = false)
    private OrderType type;

    @Enumerated(EnumType.STRING)
    @Column(name = "time_in_force", nullable = false, length = 10, updatable = false)
    private TimeInForce timeInForce;

    @Column(name = "price", precision = 24, scale = 8)
    private BigDecimal price;

    @Column(name = "quantity", nullable = false, precision = 32, scale = 8)
    private BigDecimal quantity;

    @Column(name = "stop_price", precision = 24, scale = 8)
    private BigDecimal stopPrice;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private OrderStatus status;

    @Column(name = "filled_quantity", nullable = false, precision = 32, scale = 8)
    private BigDecimal filledQuantity;

    @Column(name = "filled_quote_quantity", nullable = false, precision = 32, scale = 8)
    private BigDecimal filledQuoteQuantity;

    @Column(name = "avg_price", nullable = false, precision = 24, scale = 8)
    private BigDecimal avgPrice;

    @Column(name = "total_fee", nullable = false, precision = 32, scale = 8)
    private BigDecimal totalFee;

    @Column(name = "fee_asset", length = 10)
    private String feeAsset;

    @CreatedDate
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @LastModifiedDate
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    /** Protected no-argument constructor required by JPA. */
    protected OrderEntity() {}

    /** Constructs a newly placed order in PENDING_NEW status with zeroed execution counters. */
    public OrderEntity(
            UUID id,
            String clientOrderId,
            UUID userId,
            String symbol,
            OrderSide side,
            OrderType type,
            TimeInForce timeInForce,
            BigDecimal price,
            BigDecimal quantity,
            BigDecimal stopPrice,
            OrderStatus status,
            Instant createdAt,
            Instant updatedAt) {
        this.id = Objects.requireNonNull(id, "id must not be null");
        this.clientOrderId = clientOrderId;
        this.userId = Objects.requireNonNull(userId, "userId must not be null");
        this.symbol = Objects.requireNonNull(symbol, "symbol must not be null");
        this.side = Objects.requireNonNull(side, "side must not be null");
        this.type = Objects.requireNonNull(type, "type must not be null");
        this.timeInForce = Objects.requireNonNull(timeInForce, "timeInForce must not be null");
        this.price = price;
        this.quantity = Objects.requireNonNull(quantity, "quantity must not be null");
        this.stopPrice = stopPrice;
        this.status = Objects.requireNonNull(status, "status must not be null");
        this.filledQuantity = BigDecimal.ZERO;
        this.filledQuoteQuantity = BigDecimal.ZERO;
        this.avgPrice = BigDecimal.ZERO;
        this.totalFee = BigDecimal.ZERO;
        this.createdAt = Objects.requireNonNull(createdAt, "createdAt must not be null");
        this.updatedAt = Objects.requireNonNull(updatedAt, "updatedAt must not be null");
    }

    public UUID getId() {
        return id;
    }

    public String getClientOrderId() {
        return clientOrderId;
    }

    public UUID getUserId() {
        return userId;
    }

    public String getSymbol() {
        return symbol;
    }

    public OrderSide getSide() {
        return side;
    }

    public OrderType getType() {
        return type;
    }

    public TimeInForce getTimeInForce() {
        return timeInForce;
    }

    public BigDecimal getPrice() {
        return price;
    }

    public BigDecimal getQuantity() {
        return quantity;
    }

    public BigDecimal getStopPrice() {
        return stopPrice;
    }

    public OrderStatus getStatus() {
        return status;
    }

    public BigDecimal getFilledQuantity() {
        return filledQuantity;
    }

    public BigDecimal getFilledQuoteQuantity() {
        return filledQuoteQuantity;
    }

    public BigDecimal getAvgPrice() {
        return avgPrice;
    }

    public BigDecimal getTotalFee() {
        return totalFee;
    }

    public String getFeeAsset() {
        return feeAsset;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof OrderEntity that)) {
            return false;
        }
        return id != null && Objects.equals(id, that.id);
    }

    @Override
    public int hashCode() {
        return getClass().hashCode();
    }
}
