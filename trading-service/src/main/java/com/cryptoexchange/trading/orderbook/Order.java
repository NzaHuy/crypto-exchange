package com.cryptoexchange.trading.orderbook;

import com.cryptoexchange.common.enums.OrderSide;
import com.cryptoexchange.common.enums.OrderStatus;
import com.cryptoexchange.common.enums.OrderType;
import com.cryptoexchange.common.enums.TimeInForce;
import com.cryptoexchange.common.model.Symbol;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Intrusive doubly linked list node representing an active, resting, or conditional stop order.
 * Package-private pointers (prev, next, parentBucket, parentStopBucket) avoid wrapper node
 * allocations (Zero-GC).
 */
public final class Order {

    private final long orderId;
    private final UUID externalOrderId;
    private final UUID userId;
    private final Symbol symbol;
    private final OrderSide side;
    private OrderType type;
    private final TimeInForce timeInForce;
    private final long price;
    private final long stopPrice;
    private final long executionPriceBound;
    private final long initialQuantity;
    private long remainingQuantity;
    private OrderStatus status;
    private final long timestamp;
    private Instant triggerTimestamp;

    // Intrusive pointers for FIFO queue inside PriceBucket / StopBucket
    Order prev;
    Order next;
    PriceBucket parentBucket;
    StopBucket parentStopBucket;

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
                0L,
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
        return market(orderId, externalOrderId, userId, symbol, side, quantity, timestamp, 0L);
    }

    public static Order market(
            long orderId,
            UUID externalOrderId,
            UUID userId,
            Symbol symbol,
            OrderSide side,
            long quantity,
            long timestamp,
            long executionPriceBound) {
        return new Order(
                orderId,
                externalOrderId,
                userId,
                symbol,
                side,
                OrderType.MARKET,
                TimeInForce.IOC,
                0L,
                0L,
                quantity,
                OrderStatus.NEW,
                timestamp,
                false,
                executionPriceBound);
    }

    public static Order stopLimit(
            long orderId,
            UUID externalOrderId,
            UUID userId,
            Symbol symbol,
            OrderSide side,
            long price,
            long stopPrice,
            long quantity,
            long timestamp) {
        return stopLimit(
                orderId,
                externalOrderId,
                userId,
                symbol,
                side,
                price,
                stopPrice,
                quantity,
                TimeInForce.GTC,
                timestamp);
    }

    public static Order stopLimit(
            long orderId,
            UUID externalOrderId,
            UUID userId,
            Symbol symbol,
            OrderSide side,
            long price,
            long stopPrice,
            long quantity,
            TimeInForce timeInForce,
            long timestamp) {
        return new Order(
                orderId,
                externalOrderId,
                userId,
                symbol,
                side,
                OrderType.STOP_LIMIT,
                timeInForce,
                price,
                stopPrice,
                quantity,
                OrderStatus.UNTRIGGERED,
                timestamp);
    }

    public static Order restore(
            long orderId,
            UUID externalOrderId,
            UUID userId,
            Symbol symbol,
            OrderSide side,
            OrderType type,
            TimeInForce timeInForce,
            long price,
            long stopPrice,
            long initialQuantity,
            long remainingQuantity,
            OrderStatus status,
            long timestamp) {
        if (remainingQuantity <= 0 || remainingQuantity > initialQuantity) {
            throw new IllegalArgumentException(
                    "remainingQuantity must be between 1 and initialQuantity, got: "
                            + remainingQuantity
                            + " / "
                            + initialQuantity);
        }
        Order order =
                new Order(
                        orderId,
                        externalOrderId,
                        userId,
                        symbol,
                        side,
                        type,
                        timeInForce,
                        price,
                        stopPrice,
                        initialQuantity,
                        status,
                        timestamp,
                        true);
        order.remainingQuantity = remainingQuantity;
        return order;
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
        this(
                orderId,
                externalOrderId,
                userId,
                symbol,
                side,
                type,
                timeInForce,
                price,
                0L,
                quantity,
                status,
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
            long stopPrice,
            long quantity,
            OrderStatus status,
            long timestamp) {
        this(
                orderId,
                externalOrderId,
                userId,
                symbol,
                side,
                type,
                timeInForce,
                price,
                stopPrice,
                quantity,
                status,
                timestamp,
                false);
    }

    private Order(
            long orderId,
            UUID externalOrderId,
            UUID userId,
            Symbol symbol,
            OrderSide side,
            OrderType type,
            TimeInForce timeInForce,
            long price,
            long stopPrice,
            long quantity,
            OrderStatus status,
            long timestamp,
            boolean restored) {
        this(
                orderId,
                externalOrderId,
                userId,
                symbol,
                side,
                type,
                timeInForce,
                price,
                stopPrice,
                quantity,
                status,
                timestamp,
                restored,
                0L);
    }

    private Order(
            long orderId,
            UUID externalOrderId,
            UUID userId,
            Symbol symbol,
            OrderSide side,
            OrderType type,
            TimeInForce timeInForce,
            long price,
            long stopPrice,
            long quantity,
            OrderStatus status,
            long timestamp,
            boolean restored,
            long executionPriceBound) {
        if (orderId <= 0) {
            throw new IllegalArgumentException("orderId must be positive");
        }
        if (type == OrderType.MARKET) {
            if (price != 0L) {
                throw new IllegalArgumentException("MARKET orders must have price = 0");
            }
            if (stopPrice != 0L) {
                throw new IllegalArgumentException("MARKET orders must not specify stopPrice");
            }
            if (executionPriceBound < 0L) {
                throw new IllegalArgumentException("executionPriceBound must not be negative");
            }
        } else {
            if (executionPriceBound != 0L) {
                throw new IllegalArgumentException(
                        "executionPriceBound is only allowed for MARKET orders");
            }
            if (type == OrderType.STOP_LIMIT) {
                if (price <= 0) {
                    throw new IllegalArgumentException(
                            "STOP_LIMIT orders must have positive price");
                }
                if (stopPrice <= 0) {
                    throw new IllegalArgumentException(
                            "STOP_LIMIT orders must have positive stopPrice");
                }
                if (status != OrderStatus.UNTRIGGERED) {
                    throw new IllegalArgumentException(
                            "STOP_LIMIT orders must have UNTRIGGERED status on creation");
                }
            } else {
                if (price <= 0) {
                    throw new IllegalArgumentException("price must be positive");
                }
                // Triggered STOP_LIMIT orders convert to LIMIT while preserving their original
                // stopPrice, so snapshot restoration allows stopPrice >= 0 on LIMIT orders.
                if (!restored && stopPrice != 0L) {
                    throw new IllegalArgumentException("LIMIT orders must not specify stopPrice");
                }
                if (restored && stopPrice < 0L) {
                    throw new IllegalArgumentException("stopPrice must not be negative");
                }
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
        this.stopPrice = stopPrice;
        this.executionPriceBound = executionPriceBound;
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

    public boolean isStopLimit() {
        return type == OrderType.STOP_LIMIT;
    }

    /**
     * Evaluates whether this stop-limit order is triggered by the given Last Traded Price (LTP).
     *
     * @param ltp current Last Traded Price
     * @return true if stop condition is satisfied, false otherwise
     */
    public boolean isTriggeredBy(long ltp) {
        if (!isStopLimit() || ltp <= 0) {
            return false;
        }
        return (side == OrderSide.BUY) ? (ltp >= stopPrice) : (ltp <= stopPrice);
    }

    /**
     * Converts a STOP_LIMIT order to an active LIMIT order upon triggering. Transitions status to
     * TRIGGERED.
     *
     * @throws IllegalStateException if this order is not a STOP_LIMIT order
     */
    public void convertToLimit() {
        if (this.type != OrderType.STOP_LIMIT) {
            throw new IllegalStateException(
                    "Only STOP_LIMIT orders can be converted to LIMIT, current type: " + this.type);
        }
        this.type = OrderType.LIMIT;
        this.status = OrderStatus.TRIGGERED;
    }

    public TimeInForce getTimeInForce() {
        return timeInForce;
    }

    public long getPrice() {
        return price;
    }

    public long getStopPrice() {
        return stopPrice;
    }

    public long getExecutionPriceBound() {
        return executionPriceBound;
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

    StopBucket getParentStopBucket() {
        return parentStopBucket;
    }

    public void setStatus(OrderStatus status) {
        this.status = Objects.requireNonNull(status, "status must not be null");
    }

    public Instant getTriggerTimestamp() {
        return triggerTimestamp;
    }

    public void setTriggerTimestamp(Instant triggerTimestamp) {
        this.triggerTimestamp = triggerTimestamp;
    }
}
