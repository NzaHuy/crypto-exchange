package com.cryptoexchange.trading.orderbook;

import com.cryptoexchange.common.enums.OrderSide;
import com.cryptoexchange.common.enums.OrderStatus;
import java.util.Objects;
import java.util.UUID;

/**
 * Intrusive doubly linked list node representing an active or resting order. Package-private
 * pointers (prev, next, bucket) avoid wrapper node allocations (Zero-GC).
 */
public final class Order {

    private final long orderId;
    private final UUID externalOrderId;
    private final UUID userId;
    private final OrderSide side;
    private final long price;
    private final long initialQuantity;
    private long remainingQuantity;
    private OrderStatus status;
    private final long timestamp;

    // Intrusive pointers for FIFO queue inside PriceBucket
    Order prev;
    Order next;
    PriceBucket bucket;

    public Order(
            long orderId,
            UUID externalOrderId,
            UUID userId,
            OrderSide side,
            long price,
            long quantity,
            long timestamp) {
        this(orderId, externalOrderId, userId, side, price, quantity, OrderStatus.NEW, timestamp);
    }

    public Order(
            long orderId,
            UUID externalOrderId,
            UUID userId,
            OrderSide side,
            long price,
            long quantity,
            OrderStatus status,
            long timestamp) {
        if (orderId <= 0) {
            throw new IllegalArgumentException("orderId must be positive");
        }
        if (price <= 0) {
            throw new IllegalArgumentException("price must be positive");
        }
        if (quantity <= 0) {
            throw new IllegalArgumentException("quantity must be positive");
        }
        this.orderId = orderId;
        this.externalOrderId = externalOrderId;
        this.userId = Objects.requireNonNull(userId, "userId must not be null");
        this.side = Objects.requireNonNull(side, "side must not be null");
        this.price = price;
        this.initialQuantity = quantity;
        this.remainingQuantity = quantity;
        this.status = Objects.requireNonNull(status, "status must not be null");
        this.timestamp = timestamp;
    }

    public long getOrderId() {
        return orderId;
    }

    public UUID getExternalOrderId() {
        return externalOrderId;
    }

    public UUID getUserId() {
        return userId;
    }

    public OrderSide getSide() {
        return side;
    }

    public long getPrice() {
        return price;
    }

    public long getInitialQuantity() {
        return initialQuantity;
    }

    public long getRemainingQuantity() {
        return remainingQuantity;
    }

    public OrderStatus getStatus() {
        return status;
    }

    public long getTimestamp() {
        return timestamp;
    }

    PriceBucket getBucket() {
        return bucket;
    }

    public boolean isFilled() {
        return remainingQuantity == 0;
    }

    /**
     * Reduces the remaining quantity of this order (used during trade execution).
     *
     * @param delta the quantity to deduct
     */
    public void reduceQuantity(long delta) {
        if (delta <= 0) {
            throw new IllegalArgumentException("Delta must be positive");
        }
        if (delta > remainingQuantity) {
            throw new IllegalArgumentException(
                    "Delta " + delta + " exceeds remaining quantity " + remainingQuantity);
        }
        this.remainingQuantity -= delta;
        if (this.remainingQuantity == 0) {
            this.status = OrderStatus.FILLED;
        } else {
            this.status = OrderStatus.PARTIALLY_FILLED;
        }
    }

    void setStatus(OrderStatus status) {
        this.status = status;
    }
}
