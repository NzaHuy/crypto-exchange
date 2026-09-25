package com.cryptoexchange.trading.orderbook;

import com.cryptoexchange.common.enums.OrderSide;
import com.cryptoexchange.common.enums.OrderStatus;
import com.cryptoexchange.common.model.Symbol;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectRBTreeMap;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * In-memory order book for a single trading pair using FastUtil primitive collections. Uses
 * Long2ObjectRBTreeMap for price levels (bids descending, asks ascending), intrusive doubly linked
 * lists (PriceBucket) for FIFO time priority, and Long2ObjectOpenHashMap for O(1) order lookups and
 * cancellations.
 *
 * <p>Thread safety: Not thread-safe by design. Must be executed within a single-threaded event loop
 * / actor per trading pair.
 */
public class OrderBook {

    private final Symbol symbol;
    private final Long2ObjectRBTreeMap<PriceBucket> bids;
    private final Long2ObjectRBTreeMap<PriceBucket> asks;
    private final Long2ObjectOpenHashMap<Order> ordersById;

    public OrderBook(Symbol symbol) {
        this.symbol = Objects.requireNonNull(symbol, "symbol must not be null");
        // Bids: highest price first (descending)
        this.bids = new Long2ObjectRBTreeMap<>((p1, p2) -> Long.compare(p2, p1));
        // Asks: lowest price first (natural ascending)
        this.asks = new Long2ObjectRBTreeMap<>();
        this.ordersById = new Long2ObjectOpenHashMap<>();
    }

    public Symbol getSymbol() {
        return symbol;
    }

    /**
     * Adds a resting limit order to the appropriate side of the book (tail for FIFO time priority).
     *
     * @param order the limit order to add
     * @return true if added successfully, false if orderId already exists
     */
    public boolean addRestingOrder(Order order) {
        if (order == null) {
            throw new IllegalArgumentException("order must not be null");
        }
        if (ordersById.containsKey(order.getOrderId())) {
            return false;
        }

        Long2ObjectRBTreeMap<PriceBucket> bookSide =
                (order.getSide() == OrderSide.BUY) ? bids : asks;
        long price = order.getPrice();

        PriceBucket bucket = bookSide.get(price);
        if (bucket == null) {
            bucket = new PriceBucket(price);
            bookSide.put(price, bucket);
        }

        bucket.append(order);
        ordersById.put(order.getOrderId(), order);
        return true;
    }

    /**
     * Cancels an order in O(1) time by unlinking it from its PriceBucket and cleaning up empty
     * price levels.
     *
     * @param orderId ID of the order to cancel
     * @return the unlinked Order with status CANCELLED, or null if not found
     */
    public Order cancelOrder(long orderId) {
        Order order = ordersById.remove(orderId);
        if (order == null) {
            return null;
        }

        PriceBucket bucket = order.getBucket();
        if (bucket != null) {
            bucket.remove(order);
            if (bucket.isEmpty()) {
                if (order.getSide() == OrderSide.BUY) {
                    bids.remove(bucket.getPrice());
                } else {
                    asks.remove(bucket.getPrice());
                }
            }
        }

        order.setStatus(OrderStatus.CANCELLED);
        return order;
    }

    /**
     * Retrieves an order by orderId in O(1) time.
     *
     * @param orderId the orderId
     * @return the Order, or null if not present
     */
    public Order getOrder(long orderId) {
        return ordersById.get(orderId);
    }

    /**
     * Gets the best bid price (highest buy price).
     *
     * @return highest bid price, or 0 if bids book is empty
     */
    public long getBestBid() {
        return bids.isEmpty() ? 0L : bids.firstLongKey();
    }

    /**
     * Gets the best ask price (lowest sell price).
     *
     * @return lowest ask price, or 0 if asks book is empty
     */
    public long getBestAsk() {
        return asks.isEmpty() ? 0L : asks.firstLongKey();
    }

    /** Number of discrete bid price levels with liquidity. */
    public int bidLevelsCount() {
        return bids.size();
    }

    /** Number of discrete ask price levels with liquidity. */
    public int askLevelsCount() {
        return asks.size();
    }

    /** Total number of active resting orders across all price levels. */
    public int totalOrdersCount() {
        return ordersById.size();
    }

    /**
     * Extracts an immutable L2 market depth snapshot up to maxLevels on each side.
     *
     * @param maxLevels maximum number of price levels to return per side
     * @return OrderBookDepth snapshot
     */
    public OrderBookDepth getDepth(int maxLevels) {
        int limit = maxLevels > 0 ? maxLevels : 10;

        List<PriceLevelView> bidViews = new ArrayList<>(Math.min(limit, bids.size()));
        int count = 0;
        for (Long2ObjectMap.Entry<PriceBucket> entry : bids.long2ObjectEntrySet()) {
            PriceBucket bucket = entry.getValue();
            bidViews.add(
                    new PriceLevelView(
                            bucket.getPrice(), bucket.getTotalVolume(), bucket.getOrderCount()));
            if (++count >= limit) {
                break;
            }
        }

        List<PriceLevelView> askViews = new ArrayList<>(Math.min(limit, asks.size()));
        count = 0;
        for (Long2ObjectMap.Entry<PriceBucket> entry : asks.long2ObjectEntrySet()) {
            PriceBucket bucket = entry.getValue();
            askViews.add(
                    new PriceLevelView(
                            bucket.getPrice(), bucket.getTotalVolume(), bucket.getOrderCount()));
            if (++count >= limit) {
                break;
            }
        }

        return new OrderBookDepth(symbol, bidViews, askViews);
    }
}
