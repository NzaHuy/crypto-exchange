package com.cryptoexchange.trading.orderbook;

import com.cryptoexchange.common.enums.OrderSide;
import com.cryptoexchange.common.enums.OrderStatus;
import com.cryptoexchange.common.enums.OrderType;
import com.cryptoexchange.common.enums.TimeInForce;
import com.cryptoexchange.common.model.Symbol;
import java.util.Objects;
import java.util.UUID;

/**
 * Intrusive doubly linked list node representing an active or resting order. Package-private
 * pointers (prev, next, parentBucket) avoid wrapper node allocations (Zero-GC).
 */
public final class Order {

    private final long orderId;
    private final UUID externalOrderId;
    private final UUID userId;
    private final Symbol symbol;
    private final OrderSide side;
    private final OrderType type;
    private final TimeInForce timeInForce;
    private final long price;
    private final long initialQuantity;
    private long remainingQuantity;
    private OrderStatus status;
    private final long timestamp;

    // Intrusive pointers for FIFO queue inside PriceBucket
    Order prev;
    Order next;
    PriceBucket parentBucket;

    public Order(
            long orderId,
            UUID externalOrderId,
            UUID userId,
            Symbol symbol,
            OrderSide side,
            long price,
            long quantity,
            long timestamp) {
        this(
                orderId,
                externalOrderId,
                userId,
                symbol,
                side,
                OrderType.LIMIT,
                TimeInForce.GTC,
                price,
                quantity,
                OrderStatus.NEW,
                timestamp);
    }

    public static Order market(
            long orderId,
            UUID externalOrderId,
            UUID userId,
            Symbol symbol,
            OrderSide side,
            long quantity,
            long timestamp) {
        return new Order(
                orderId,
                externalOrderId,
                userId,
                symbol,
                side,
                OrderType.MARKET,
                TimeInForce.IOC,
                0L,
                quantity,
                OrderStatus.NEW,
                timestamp);
    }

    public Order(
            long orderId,
            UUID externalOrderId,
            UUID userId,
            Symbol symbol,
            OrderSide side,
            OrderType type,
            TimeInForce timeInForce,
            long price,
            long quantity,
            OrderStatus status,
            long timestamp) {
        if (orderId <= 0) {
            throw new IllegalArgumentException("orderId must be positive");
        }
        if (type == OrderType.MARKET) {
            if (price != 0L) {
                throw new IllegalArgumentException("MARKET orders must have price = 0");
            }
        } else {
            if (price <= 0) {
                throw new IllegalArgumentException("price must be positive");
            }
        }
        if (quantity <= 0) {
            throw new IllegalArgumentException("quantity must be positive");
        }
        this.orderId = orderId;
        this.externalOrderId =
                Objects.requireNonNull(externalOrderId, "externalOrderId must not be null");
        this.userId = Objects.requireNonNull(userId, "userId must not be null");
        this.symbol = Objects.requireNonNull(symbol, "symbol must not be null");
        this.side = Objects.requireNonNull(side, "side must not be null");
        this.type = Objects.requireNonNull(type, "type must not be null");
        this.timeInForce = Objects.requireNonNull(timeInForce, "timeInForce must not be null");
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

    public Symbol getSymbol() {
        return symbol;
    }

    public OrderSide getSide() {
        return side;
    }

    public OrderType getType() {
        return type;
    }

    public boolean isMarket() {
        return type == OrderType.MARKET;
    }

    public boolean isLimit() {
        return type == OrderType.LIMIT;
    }

    public TimeInForce getTimeInForce() {
        return timeInForce;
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

    public long getFilledQuantity() {
        return initialQuantity - remainingQuantity;
    }

    public void reduceRemainingQuantity(long quantity) {
        if (quantity <= 0) {
            throw new IllegalArgumentException("quantity to reduce must be positive: " + quantity);
        }
        if (quantity > this.remainingQuantity) {
            throw new IllegalArgumentException(
                    "Cannot reduce quantity "
                            + quantity
                            + " which exceeds remainingQuantity "
                            + this.remainingQuantity);
        }
        this.remainingQuantity -= quantity;
    }

    PriceBucket getParentBucket() {
        return parentBucket;
    }

    public void setStatus(OrderStatus status) {
        this.status = Objects.requireNonNull(status, "status must not be null");
    }
}
