package com.cryptoexchange.trading.orderbook;

import com.cryptoexchange.common.enums.OrderStatus;
import java.util.UUID;

/**
 * An intrusive doubly linked list representing a single price level in the order book. Maintains
 * FIFO time priority without wrapper node allocations and tracks aggregate volume.
 */
final class PriceBucket {

    private final long price;
    private long totalVolume;
    private int orderCount;

    Order head;
    Order tail;

    PriceBucket(long price) {
        if (price <= 0) {
            throw new IllegalArgumentException("price must be positive");
        }
        this.price = price;
    }

    /**
     * Appends an order to the tail of this bucket (FIFO time priority).
     *
     * @param order the order to append
     */
    public void append(Order order) {
        if (order == null) {
            throw new IllegalArgumentException("order must not be null");
        }
        if (order.getPrice() != this.price) {
            throw new IllegalArgumentException(
                    "Order price "
                            + order.getPrice()
                            + " does not match bucket price "
                            + this.price);
        }
        if (order.parentBucket != null) {
            throw new IllegalStateException("Order is already attached to a bucket");
        }

        long newTotalVolume = Math.addExact(this.totalVolume, order.getRemainingQuantity());

        order.parentBucket = this;
        order.prev = tail;
        order.next = null;

        if (tail != null) {
            tail.next = order;
        } else {
            head = order;
        }
        tail = order;

        this.totalVolume = newTotalVolume;
        this.orderCount++;
    }

    /**
     * Unlinks an order from this bucket in O(1) time.
     *
     * @param order the order to remove
     */
    public void remove(Order order) {
        if (order == null || order.parentBucket != this) {
            return;
        }

        long newTotalVolume = Math.subtractExact(this.totalVolume, order.getRemainingQuantity());
        if (newTotalVolume < 0) {
            throw new IllegalStateException("Bucket totalVolume cannot become negative");
        }
        if (this.orderCount == 1 && newTotalVolume != 0L) {
            throw new IllegalStateException(
                    "Accounting mismatch: orderCount is 0 but remaining volume is "
                            + newTotalVolume);
        }

        if (order.prev != null) {
            order.prev.next = order.next;
        } else {
            head = order.next;
        }

        if (order.next != null) {
            order.next.prev = order.prev;
        } else {
            tail = order.prev;
        }

        this.orderCount--;
        if (this.orderCount == 0) {
            this.totalVolume = 0L;
            this.head = null;
            this.tail = null;
        } else {
            this.totalVolume = newTotalVolume;
        }

        order.prev = null;
        order.next = null;
        order.parentBucket = null;
    }

    /**
     * Reduces the volume of a resting order in-place upon a partial match, preserving FIFO time
     * priority at this price level without wrapper node allocations or pointer unlinking.
     *
     * @param order the resting order to reduce
     * @param filledQuantity the quantity matched in this execution
     * @throws IllegalArgumentException if order is null, does not belong to this bucket,
     *     filledQuantity <= 0, or filledQuantity >= remainingQuantity (full fill should use remove)
     */
    public void reduceOrderVolume(Order order, long filledQuantity) {
        if (order == null) {
            throw new IllegalArgumentException("order must not be null");
        }
        if (order.parentBucket != this) {
            throw new IllegalArgumentException("Order does not belong to this PriceBucket");
        }
        if (filledQuantity <= 0) {
            throw new IllegalArgumentException(
                    "filledQuantity must be strictly positive: " + filledQuantity);
        }
        if (filledQuantity >= order.getRemainingQuantity()) {
            throw new IllegalArgumentException(
                    "filledQuantity "
                            + filledQuantity
                            + " must be strictly less than remainingQuantity "
                            + order.getRemainingQuantity()
                            + " (use remove for complete fill)");
        }

        long newTotalVolume = Math.subtractExact(this.totalVolume, filledQuantity);
        if (newTotalVolume <= 0) {
            throw new IllegalStateException(
                    "Bucket totalVolume cannot become non-positive on partial fill: "
                            + newTotalVolume);
        }

        order.reduceRemainingQuantity(filledQuantity);
        order.setStatus(OrderStatus.PARTIALLY_FILLED);
        this.totalVolume = newTotalVolume;
    }

    /**
     * Calculates the fillable volume in this bucket up to requiredQuantity, strictly excluding
     * orders belonging to takerUserId for Self-Trade Prevention (STP).
     *
     * @param maxNeeded maximum volume needed from this bucket
     * @param takerUserId user ID to exclude from fillable volume count (STP)
     * @return fillable volume available in this bucket (<= maxNeeded)
     */
    long calculateFillableVolume(long maxNeeded, UUID takerUserId) {
        if (maxNeeded <= 0 || this.head == null) {
            return 0L;
        }
        long fillable = 0L;
        Order node = this.head;
        while (node != null) {
            if (takerUserId == null || !takerUserId.equals(node.getUserId())) {
                long remaining = node.getRemainingQuantity();
                if (maxNeeded - fillable <= remaining) {
                    return maxNeeded;
                }
                fillable += remaining;
            }
            node = node.next;
        }
        return fillable;
    }

    /**
     * Validates structural and mathematical invariants of this bucket. Package-private for testing
     * and invariant assertion without exposing mutable internals.
     */
    void validateInvariants() {
        if (orderCount < 0) {
            throw new IllegalStateException("orderCount cannot be negative: " + orderCount);
        }
        if (totalVolume < 0) {
            throw new IllegalStateException("totalVolume cannot be negative: " + totalVolume);
        }
        if (orderCount == 0) {
            if (head != null || tail != null || totalVolume != 0L) {
                throw new IllegalStateException(
                        "Empty bucket must have null head/tail and 0 totalVolume. State: head="
                                + head
                                + ", tail="
                                + tail
                                + ", totalVolume="
                                + totalVolume);
            }
            return;
        }
        if (head == null || tail == null) {
            throw new IllegalStateException("Non-empty bucket must have non-null head and tail");
        }
        if (head.prev != null) {
            throw new IllegalStateException("Head order must have null prev");
        }
        if (tail.next != null) {
            throw new IllegalStateException("Tail order must have null next");
        }

        int traversedCount = 0;
        long calculatedVolume = 0L;
        Order current = head;
        Order previous = null;

        while (current != null) {
            if (current.parentBucket != this) {
                throw new IllegalStateException("Order in bucket has invalid parentBucket pointer");
            }
            if (current.getPrice() != this.price) {
                throw new IllegalStateException("Order price does not match bucket price");
            }
            if (current.prev != previous) {
                throw new IllegalStateException(
                        "Corrupted prev pointer at order " + current.getOrderId());
            }
            traversedCount++;
            calculatedVolume = Math.addExact(calculatedVolume, current.getRemainingQuantity());
            previous = current;
            current = current.next;
        }

        if (previous != tail) {
            throw new IllegalStateException("Traversed list tail does not match bucket tail");
        }
        if (traversedCount != orderCount) {
            throw new IllegalStateException(
                    "Traversed order count "
                            + traversedCount
                            + " does not match orderCount "
                            + orderCount);
        }
        if (calculatedVolume != totalVolume) {
            throw new IllegalStateException(
                    "Calculated volume "
                            + calculatedVolume
                            + " does not match totalVolume "
                            + totalVolume);
        }
    }

    public boolean isEmpty() {
        return orderCount == 0;
    }

    public long getPrice() {
        return price;
    }

    public long getTotalVolume() {
        return totalVolume;
    }

    public int getOrderCount() {
        return orderCount;
    }

    public Order getHead() {
        return head;
    }

    public Order getTail() {
        return tail;
    }

    public PriceLevelView toPriceLevelView() {
        return new PriceLevelView(price, totalVolume, orderCount);
    }
}
