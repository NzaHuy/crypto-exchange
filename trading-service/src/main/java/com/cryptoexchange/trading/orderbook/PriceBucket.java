package com.cryptoexchange.trading.orderbook;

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

        order.parentBucket = this;
        order.prev = tail;
        order.next = null;

        if (tail != null) {
            tail.next = order;
        } else {
            head = order;
        }
        tail = order;

        totalVolume += order.getRemainingQuantity();
        orderCount++;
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

        totalVolume -= order.getRemainingQuantity();
        orderCount--;

        order.prev = null;
        order.next = null;
        order.parentBucket = null;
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
