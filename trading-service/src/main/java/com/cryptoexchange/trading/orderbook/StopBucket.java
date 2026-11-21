package com.cryptoexchange.trading.orderbook;

/**
 * An intrusive doubly linked list representing a single stop-price level in the stop order book.
 * Maintains FIFO time priority without wrapper node allocations and tracks aggregate volume.
 */
final class StopBucket {

    private final long stopPrice;
    private long totalVolume;
    private int orderCount;

    Order head;
    Order tail;

    StopBucket(long stopPrice) {
        if (stopPrice <= 0) {
            throw new IllegalArgumentException("stopPrice must be positive");
        }
        this.stopPrice = stopPrice;
    }

    /**
     * Appends an order to the tail of this stop bucket (FIFO time priority).
     *
     * @param order the stop order to append
     */
    public void append(Order order) {
        if (order == null) {
            throw new IllegalArgumentException("order must not be null");
        }
        if (order.getStopPrice() != this.stopPrice) {
            throw new IllegalArgumentException(
                    "Order stopPrice "
                            + order.getStopPrice()
                            + " does not match bucket stopPrice "
                            + this.stopPrice);
        }
        if (order.parentStopBucket != null) {
            throw new IllegalStateException("Order is already attached to a stop bucket");
        }

        long newTotalVolume = Math.addExact(this.totalVolume, order.getRemainingQuantity());

        order.parentStopBucket = this;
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
     * Unlinks an order from this stop bucket in O(1) time.
     *
     * @param order the stop order to remove
     */
    public void remove(Order order) {
        if (order == null || order.parentStopBucket != this) {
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
        order.parentStopBucket = null;
    }

    /**
     * Unlinks and returns the head order from this stop bucket.
     *
     * @return the head order, or null if the bucket is empty
     */
    public Order pollFirst() {
        if (head == null) {
            return null;
        }
        Order first = head;
        remove(first);
        return first;
    }

    public boolean isEmpty() {
        return orderCount == 0;
    }

    public long getStopPrice() {
        return stopPrice;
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

    /**
     * Validates structural and mathematical invariants of this stop bucket. Package-private for
     * testing and invariant assertion without exposing mutable internals.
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
            if (current.parentStopBucket != this) {
                throw new IllegalStateException(
                        "Order in bucket has invalid parentStopBucket pointer");
            }
            if (current.getStopPrice() != this.stopPrice) {
                throw new IllegalStateException("Order stopPrice does not match bucket stopPrice");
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
}
