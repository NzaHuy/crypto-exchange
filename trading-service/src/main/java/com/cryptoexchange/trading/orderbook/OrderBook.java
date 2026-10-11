package com.cryptoexchange.trading.orderbook;

import com.cryptoexchange.common.enums.OrderSide;
import com.cryptoexchange.common.enums.OrderStatus;
import com.cryptoexchange.common.enums.OrderType;
import com.cryptoexchange.common.enums.TimeInForce;
import com.cryptoexchange.common.model.Symbol;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectRBTreeMap;
import it.unimi.dsi.fastutil.longs.LongComparator;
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
    private long totalBidVolume;
    private long totalAskVolume;

    public OrderBook(Symbol symbol) {
        this.symbol = Objects.requireNonNull(symbol, "symbol must not be null");
        // Bids: highest price first (descending)
        this.bids =
                new Long2ObjectRBTreeMap<>(
                        (LongComparator) (long p1, long p2) -> Long.compare(p2, p1));
        // Asks: lowest price first (natural ascending)
        this.asks = new Long2ObjectRBTreeMap<>();
        this.ordersById = new Long2ObjectOpenHashMap<>();
    }

    public Symbol getSymbol() {
        return symbol;
    }

    /** Aggregate resting volume across all buy price levels. */
    public long getTotalBidVolume() {
        return totalBidVolume;
    }

    /** Aggregate resting volume across all sell price levels. */
    public long getTotalAskVolume() {
        return totalAskVolume;
    }

    /**
     * Adds a resting limit order to the appropriate side of the book (tail for FIFO time priority).
     *
     * @param order the limit order to add
     * @throws IllegalArgumentException if order is null, symbol mismatches, duplicate orderId, not
     *     LIMIT type, not GTC time-in-force, not in NEW status, or crosses the opposite book
     */
    public void addRestingOrder(Order order) {
        if (order == null) {
            throw new IllegalArgumentException("order must not be null");
        }
        if (!this.symbol.equals(order.getSymbol())) {
            throw new IllegalArgumentException(
                    "Order symbol "
                            + order.getSymbol()
                            + " does not match order book symbol "
                            + this.symbol);
        }
        if (order.getType() != OrderType.LIMIT) {
            throw new IllegalArgumentException("Only LIMIT orders can rest on the order book");
        }
        if (order.getTimeInForce() != TimeInForce.GTC) {
            throw new IllegalArgumentException(
                    "Only GTC limit orders are supported for resting book");
        }
        if (order.getStatus() != OrderStatus.NEW) {
            throw new IllegalArgumentException(
                    "Only orders with NEW status can be added to the resting book");
        }
        if (ordersById.containsKey(order.getOrderId())) {
            throw new IllegalArgumentException("Duplicate orderId: " + order.getOrderId());
        }

        if (order.getSide() == OrderSide.BUY
                && getBestAsk() > 0
                && order.getPrice() >= getBestAsk()) {
            throw new IllegalArgumentException(
                    "Resting BUY order price "
                            + order.getPrice()
                            + " crosses best ask "
                            + getBestAsk());
        }
        if (order.getSide() == OrderSide.SELL
                && getBestBid() > 0
                && order.getPrice() <= getBestBid()) {
            throw new IllegalArgumentException(
                    "Resting SELL order price "
                            + order.getPrice()
                            + " crosses best bid "
                            + getBestBid());
        }

        long newTotalSideVolume =
                (order.getSide() == OrderSide.BUY)
                        ? Math.addExact(this.totalBidVolume, order.getRemainingQuantity())
                        : Math.addExact(this.totalAskVolume, order.getRemainingQuantity());

        Long2ObjectRBTreeMap<PriceBucket> bookSide = bookSide(order.getSide());
        long price = order.getPrice();

        PriceBucket bucket = bookSide.get(price);
        boolean isNewBucket = false;
        if (bucket == null) {
            bucket = new PriceBucket(price);
            isNewBucket = true;
        }

        // Append order first before linking bucket into tree to prevent empty bucket leaks on
        // failure
        bucket.append(order);

        if (isNewBucket) {
            bookSide.put(price, bucket);
        }
        ordersById.put(order.getOrderId(), order);

        if (order.getSide() == OrderSide.BUY) {
            this.totalBidVolume = newTotalSideVolume;
        } else {
            this.totalAskVolume = newTotalSideVolume;
        }
    }

    /**
     * Cancels an order in O(1) time by unlinking it from its PriceBucket and cleaning up empty
     * price levels.
     *
     * @param orderId ID of the order to cancel
     * @return the unlinked Order with status CANCELLED, or null if not found
     */
    public Order cancelOrder(long orderId) {
        Order order = ordersById.get(orderId);
        if (order == null) {
            return null;
        }

        long currentSideVolume =
                (order.getSide() == OrderSide.BUY) ? this.totalBidVolume : this.totalAskVolume;
        long newTotalSideVolume =
                Math.subtractExact(currentSideVolume, order.getRemainingQuantity());
        if (newTotalSideVolume < 0) {
            throw new IllegalStateException(
                    (order.getSide() == OrderSide.BUY ? "totalBidVolume" : "totalAskVolume")
                            + " cannot become negative");
        }

        ordersById.remove(orderId);
        PriceBucket bucket = order.parentBucket;
        if (bucket != null) {
            bucket.remove(order);
            if (bucket.isEmpty()) {
                bookSide(order.getSide()).remove(bucket.getPrice());
            }
        }

        if (order.getSide() == OrderSide.BUY) {
            this.totalBidVolume = newTotalSideVolume;
        } else {
            this.totalAskVolume = newTotalSideVolume;
        }

        order.setStatus(OrderStatus.CANCELLED);
        return order;
    }

    /**
     * Validates structural and mathematical invariants of this order book. Package-private for
     * testing and invariant assertion without exposing mutable internal maps.
     */
    void validateInvariants() {
        long calculatedBidVolume = 0L;
        int calculatedBidOrders = 0;
        long lastBidPrice = -1L;
        boolean firstBid = true;

        for (Long2ObjectMap.Entry<PriceBucket> entry : bids.long2ObjectEntrySet()) {
            long price = entry.getLongKey();
            PriceBucket bucket = entry.getValue();
            if (!firstBid && price >= lastBidPrice) {
                throw new IllegalStateException("Bids must be strictly descending by price");
            }
            lastBidPrice = price;
            firstBid = false;
            bucket.validateInvariants();
            calculatedBidVolume = Math.addExact(calculatedBidVolume, bucket.getTotalVolume());
            calculatedBidOrders += bucket.getOrderCount();
        }

        long calculatedAskVolume = 0L;
        int calculatedAskOrders = 0;
        long lastAskPrice = -1L;
        boolean firstAsk = true;

        for (Long2ObjectMap.Entry<PriceBucket> entry : asks.long2ObjectEntrySet()) {
            long price = entry.getLongKey();
            PriceBucket bucket = entry.getValue();
            if (!firstAsk && price <= lastAskPrice) {
                throw new IllegalStateException("Asks must be strictly ascending by price");
            }
            lastAskPrice = price;
            firstAsk = false;
            bucket.validateInvariants();
            calculatedAskVolume = Math.addExact(calculatedAskVolume, bucket.getTotalVolume());
            calculatedAskOrders += bucket.getOrderCount();
        }

        if (calculatedBidVolume != totalBidVolume) {
            throw new IllegalStateException(
                    "Calculated bid volume "
                            + calculatedBidVolume
                            + " does not match totalBidVolume "
                            + totalBidVolume);
        }
        if (calculatedAskVolume != totalAskVolume) {
            throw new IllegalStateException(
                    "Calculated ask volume "
                            + calculatedAskVolume
                            + " does not match totalAskVolume "
                            + totalAskVolume);
        }

        int totalBucketOrders = calculatedBidOrders + calculatedAskOrders;
        if (totalBucketOrders != ordersById.size()) {
            throw new IllegalStateException(
                    "Total bucket orders "
                            + totalBucketOrders
                            + " does not match ordersById size "
                            + ordersById.size());
        }

        long bestBid = getBestBid();
        long bestAsk = getBestAsk();
        if (bestBid > 0 && bestAsk > 0 && bestBid >= bestAsk) {
            throw new IllegalStateException(
                    "Order book is crossed! Best bid " + bestBid + " is >= best ask " + bestAsk);
        }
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
        return new OrderBookDepth(
                symbol, toPriceLevelViews(bids, limit), toPriceLevelViews(asks, limit));
    }

    private Long2ObjectRBTreeMap<PriceBucket> bookSide(OrderSide side) {
        return (side == OrderSide.BUY) ? bids : asks;
    }

    private List<PriceLevelView> toPriceLevelViews(
            Long2ObjectRBTreeMap<PriceBucket> side, int limit) {
        List<PriceLevelView> views = new ArrayList<>(Math.min(limit, side.size()));
        int count = 0;
        for (Long2ObjectMap.Entry<PriceBucket> entry : side.long2ObjectEntrySet()) {
            PriceBucket bucket = entry.getValue();
            views.add(bucket.toPriceLevelView());
            if (++count >= limit) {
                break;
            }
        }
        return views;
    }
}
