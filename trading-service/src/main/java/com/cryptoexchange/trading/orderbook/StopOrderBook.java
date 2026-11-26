package com.cryptoexchange.trading.orderbook;

import com.cryptoexchange.common.enums.OrderSide;
import com.cryptoexchange.common.enums.OrderStatus;
import com.cryptoexchange.common.enums.OrderType;
import com.cryptoexchange.common.model.Symbol;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectRBTreeMap;
import it.unimi.dsi.fastutil.longs.LongComparator;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

/**
 * In-memory storage for conditional Stop-Limit orders using FastUtil primitive collections.
 *
 * <p>Uses {@link Long2ObjectRBTreeMap} for priority heaps:
 *
 * <ul>
 *   <li>{@code stopBids}: Natural ascending order (Min-Heap logic) triggered when {@code LTP >=
 *       stopPrice}.
 *   <li>{@code stopAsks}: Descending order (Max-Heap logic) triggered when {@code LTP <=
 *       stopPrice}.
 * </ul>
 *
 * Uses intrusive doubly linked lists ({@link StopBucket}) for FIFO time priority within each
 * stop-price level, and {@link Long2ObjectOpenHashMap} for O(1) order lookups and cancellations.
 *
 * <p>Thread safety: Not thread-safe by design. Must be executed within the single-threaded event
 * loop per trading pair.
 */
public class StopOrderBook {

    private final Symbol symbol;
    private final Long2ObjectRBTreeMap<StopBucket> stopBids;
    private final Long2ObjectRBTreeMap<StopBucket> stopAsks;
    private final Long2ObjectOpenHashMap<Order> ordersById;
    private long totalBidVolume;
    private long totalAskVolume;
    private final ArrayDeque<Order> tempBids = new ArrayDeque<>();
    private final ArrayDeque<Order> tempAsks = new ArrayDeque<>();

    public StopOrderBook(Symbol symbol) {
        this.symbol = Objects.requireNonNull(symbol, "symbol must not be null");
        // Stop Bids: Min-heap logic (ascending by stopPrice, lowest stopPrice at top)
        this.stopBids = new Long2ObjectRBTreeMap<>();
        // Stop Asks: Max-heap logic (descending by stopPrice, highest stopPrice at top)
        this.stopAsks =
                new Long2ObjectRBTreeMap<>(
                        (LongComparator) (long p1, long p2) -> Long.compare(p2, p1));
        this.ordersById = new Long2ObjectOpenHashMap<>();
    }

    public Symbol getSymbol() {
        return symbol;
    }

    public long getTotalBidVolume() {
        return totalBidVolume;
    }

    public long getTotalAskVolume() {
        return totalAskVolume;
    }

    /**
     * Adds an untriggered stop-limit order into the appropriate stop heap.
     *
     * @param order the stop-limit order to store
     * @throws IllegalArgumentException if order violates stop-limit invariants or duplicates
     *     orderId
     */
    public void addStopOrder(Order order) {
        if (order == null) {
            throw new IllegalArgumentException("order must not be null");
        }
        if (!this.symbol.equals(order.getSymbol())) {
            throw new IllegalArgumentException(
                    "Order symbol "
                            + order.getSymbol()
                            + " does not match stop order book symbol "
                            + this.symbol);
        }
        if (order.getType() != OrderType.STOP_LIMIT) {
            throw new IllegalArgumentException(
                    "Only STOP_LIMIT orders can be added to StopOrderBook");
        }
        if (order.getStatus() != OrderStatus.UNTRIGGERED) {
            throw new IllegalArgumentException(
                    "Only orders with UNTRIGGERED status can be added to StopOrderBook");
        }
        if (order.getStopPrice() <= 0) {
            throw new IllegalArgumentException("stopPrice must be strictly positive");
        }
        if (ordersById.containsKey(order.getOrderId())) {
            throw new IllegalArgumentException("Duplicate orderId: " + order.getOrderId());
        }

        long newTotalSideVolume =
                (order.getSide() == OrderSide.BUY)
                        ? Math.addExact(this.totalBidVolume, order.getRemainingQuantity())
                        : Math.addExact(this.totalAskVolume, order.getRemainingQuantity());

        Long2ObjectRBTreeMap<StopBucket> heapSide = heapSide(order.getSide());
        long stopPrice = order.getStopPrice();

        StopBucket bucket = heapSide.get(stopPrice);
        boolean isNewBucket = false;
        if (bucket == null) {
            bucket = new StopBucket(stopPrice);
            isNewBucket = true;
        }

        bucket.append(order);

        if (isNewBucket) {
            heapSide.put(stopPrice, bucket);
        }
        ordersById.put(order.getOrderId(), order);

        if (order.getSide() == OrderSide.BUY) {
            this.totalBidVolume = newTotalSideVolume;
        } else {
            this.totalAskVolume = newTotalSideVolume;
        }
    }

    /**
     * Cancels an untriggered stop order in O(1) time by unlinking it from its StopBucket.
     *
     * @param orderId ID of the stop order to cancel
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

        StopBucket bucket = order.parentStopBucket;
        if (bucket != null) {
            bucket.remove(order);
            if (bucket.isEmpty()) {
                heapSide(order.getSide()).remove(bucket.getStopPrice());
            }
        }
        ordersById.remove(orderId);

        if (order.getSide() == OrderSide.BUY) {
            this.totalBidVolume = newTotalSideVolume;
        } else {
            this.totalAskVolume = newTotalSideVolume;
        }

        order.setStatus(OrderStatus.CANCELLED);
        return order;
    }

    /**
     * Drains and returns all stop-buy orders whose stopPrice has been crossed by LTP (LTP >=
     * stopPrice), in ascending stopPrice order and FIFO timestamp priority within each level.
     *
     * @param ltp current Last Traded Price
     * @param out collection to receive the triggered orders
     */
    public void pollTriggeredBids(long ltp, Collection<Order> out) {
        pollTriggeredBids(ltp, null, out);
    }

    /**
     * Drains and returns all stop-buy orders whose stopPrice has been crossed by LTP (LTP >=
     * stopPrice), in ascending stopPrice order and FIFO timestamp priority within each level,
     * assigning the provided trigger timestamp to each triggered order.
     *
     * @param ltp current Last Traded Price
     * @param triggerTimestamp timestamp of the trade that triggered the orders
     * @param out collection to receive the triggered orders
     */
    public void pollTriggeredBids(long ltp, Instant triggerTimestamp, Collection<Order> out) {
        if (ltp <= 0 || stopBids.isEmpty()) {
            return;
        }
        while (!stopBids.isEmpty() && stopBids.firstLongKey() <= ltp) {
            long price = stopBids.firstLongKey();
            StopBucket bucket = stopBids.remove(price);
            drainBucket(bucket, OrderSide.BUY, triggerTimestamp, out);
        }
    }

    /**
     * Drains and returns all stop-sell orders whose stopPrice has been crossed by LTP (LTP <=
     * stopPrice), in descending stopPrice order and FIFO timestamp priority within each level.
     *
     * @param ltp current Last Traded Price
     * @param out collection to receive the triggered orders
     */
    public void pollTriggeredAsks(long ltp, Collection<Order> out) {
        pollTriggeredAsks(ltp, null, out);
    }

    /**
     * Drains and returns all stop-sell orders whose stopPrice has been crossed by LTP (LTP <=
     * stopPrice), in descending stopPrice order and FIFO timestamp priority within each level,
     * assigning the provided trigger timestamp to each triggered order.
     *
     * @param ltp current Last Traded Price
     * @param triggerTimestamp timestamp of the trade that triggered the orders
     * @param out collection to receive the triggered orders
     */
    public void pollTriggeredAsks(long ltp, Instant triggerTimestamp, Collection<Order> out) {
        if (ltp <= 0 || stopAsks.isEmpty()) {
            return;
        }
        while (!stopAsks.isEmpty() && stopAsks.firstLongKey() >= ltp) {
            long price = stopAsks.firstLongKey();
            StopBucket bucket = stopAsks.remove(price);
            drainBucket(bucket, OrderSide.SELL, triggerTimestamp, out);
        }
    }

    /**
     * Drains all crossed stop orders (both bids and asks) triggered by the given LTP, merging them
     * in FIFO arrival timestamp priority to eliminate any side bias.
     *
     * @param ltp current Last Traded Price
     * @param triggerTimestamp timestamp of the trade that triggered the orders
     * @param out collection to receive the triggered orders
     */
    public void pollTriggeredOrders(long ltp, Instant triggerTimestamp, Collection<Order> out) {
        if (ltp <= 0 || isEmpty()) {
            return;
        }
        tempBids.clear();
        tempAsks.clear();
        pollTriggeredBids(ltp, triggerTimestamp, tempBids);
        pollTriggeredAsks(ltp, triggerTimestamp, tempAsks);

        while (!tempBids.isEmpty() && !tempAsks.isEmpty()) {
            if (tempBids.peekFirst().getTimestamp() <= tempAsks.peekFirst().getTimestamp()) {
                out.add(tempBids.pollFirst());
            } else {
                out.add(tempAsks.pollFirst());
            }
        }
        while (!tempBids.isEmpty()) {
            out.add(tempBids.pollFirst());
        }
        while (!tempAsks.isEmpty()) {
            out.add(tempAsks.pollFirst());
        }
    }

    private void drainBucket(
            StopBucket bucket, OrderSide side, Instant triggerTimestamp, Collection<Order> out) {
        while (!bucket.isEmpty()) {
            Order order = bucket.pollFirst();
            ordersById.remove(order.getOrderId());
            if (side == OrderSide.BUY) {
                this.totalBidVolume =
                        Math.subtractExact(this.totalBidVolume, order.getRemainingQuantity());
            } else {
                this.totalAskVolume =
                        Math.subtractExact(this.totalAskVolume, order.getRemainingQuantity());
            }
            if (triggerTimestamp != null) {
                order.setTriggerTimestamp(triggerTimestamp);
            }
            out.add(order);
        }
    }

    public Order getOrder(long orderId) {
        return ordersById.get(orderId);
    }

    public boolean isEmpty() {
        return ordersById.isEmpty();
    }

    public int totalOrdersCount() {
        return ordersById.size();
    }

    public int stopBidLevelsCount() {
        return stopBids.size();
    }

    public int stopAskLevelsCount() {
        return stopAsks.size();
    }

    public long getMinStopBidPrice() {
        return stopBids.isEmpty() ? 0L : stopBids.firstLongKey();
    }

    public long getMaxStopAskPrice() {
        return stopAsks.isEmpty() ? 0L : stopAsks.firstLongKey();
    }

    private Long2ObjectRBTreeMap<StopBucket> heapSide(OrderSide side) {
        return (side == OrderSide.BUY) ? stopBids : stopAsks;
    }

    /**
     * Validates structural and mathematical invariants of this StopOrderBook. Package-private for
     * testing and invariant assertion without exposing mutable internal maps.
     */
    void validateInvariants() {
        long calculatedBidVolume = 0L;
        int calculatedBidOrders = 0;
        long lastBidStopPrice = -1L;
        boolean firstBid = true;

        for (Long2ObjectMap.Entry<StopBucket> entry : stopBids.long2ObjectEntrySet()) {
            long price = entry.getLongKey();
            StopBucket bucket = entry.getValue();
            if (!firstBid && price <= lastBidStopPrice) {
                throw new IllegalStateException(
                        "Stop-bids must be strictly ascending by stopPrice");
            }
            lastBidStopPrice = price;
            firstBid = false;
            bucket.validateInvariants();
            calculatedBidVolume = Math.addExact(calculatedBidVolume, bucket.getTotalVolume());
            calculatedBidOrders += bucket.getOrderCount();
        }

        long calculatedAskVolume = 0L;
        int calculatedAskOrders = 0;
        long lastAskStopPrice = -1L;
        boolean firstAsk = true;

        for (Long2ObjectMap.Entry<StopBucket> entry : stopAsks.long2ObjectEntrySet()) {
            long price = entry.getLongKey();
            StopBucket bucket = entry.getValue();
            if (!firstAsk && price >= lastAskStopPrice) {
                throw new IllegalStateException(
                        "Stop-asks must be strictly descending by stopPrice");
            }
            lastAskStopPrice = price;
            firstAsk = false;
            bucket.validateInvariants();
            calculatedAskVolume = Math.addExact(calculatedAskVolume, bucket.getTotalVolume());
            calculatedAskOrders += bucket.getOrderCount();
        }

        if (calculatedBidVolume != totalBidVolume) {
            throw new IllegalStateException(
                    "Calculated stop-bid volume "
                            + calculatedBidVolume
                            + " does not match totalBidVolume "
                            + totalBidVolume);
        }
        if (calculatedAskVolume != totalAskVolume) {
            throw new IllegalStateException(
                    "Calculated stop-ask volume "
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
    }

    /**
     * Restores an untriggered stop order directly into the stop heap during snapshot recovery.
     *
     * @param order the stop order to restore
     */
    public void restoreOrder(Order order) {
        if (order == null) {
            throw new IllegalArgumentException("order must not be null");
        }
        if (!this.symbol.equals(order.getSymbol())) {
            throw new IllegalArgumentException(
                    "Order symbol "
                            + order.getSymbol()
                            + " does not match stop order book symbol "
                            + this.symbol);
        }
        if (order.getType() != OrderType.STOP_LIMIT) {
            throw new IllegalArgumentException(
                    "Only STOP_LIMIT orders can be added to StopOrderBook");
        }
        if (order.getStatus() != OrderStatus.UNTRIGGERED) {
            throw new IllegalArgumentException(
                    "Only orders with UNTRIGGERED status can be added to StopOrderBook");
        }
        if (order.getStopPrice() <= 0) {
            throw new IllegalArgumentException("stopPrice must be strictly positive");
        }
        if (ordersById.containsKey(order.getOrderId())) {
            throw new IllegalArgumentException("Duplicate orderId: " + order.getOrderId());
        }

        long newTotalSideVolume =
                (order.getSide() == OrderSide.BUY)
                        ? Math.addExact(this.totalBidVolume, order.getRemainingQuantity())
                        : Math.addExact(this.totalAskVolume, order.getRemainingQuantity());

        Long2ObjectRBTreeMap<StopBucket> heapSide = heapSide(order.getSide());
        long stopPrice = order.getStopPrice();

        StopBucket bucket = heapSide.get(stopPrice);
        boolean isNewBucket = false;
        if (bucket == null) {
            bucket = new StopBucket(stopPrice);
            isNewBucket = true;
        }

        bucket.append(order);

        if (isNewBucket) {
            heapSide.put(stopPrice, bucket);
        }
        ordersById.put(order.getOrderId(), order);

        if (order.getSide() == OrderSide.BUY) {
            this.totalBidVolume = newTotalSideVolume;
        } else {
            this.totalAskVolume = newTotalSideVolume;
        }
    }

    /**
     * Returns all untriggered stop orders for the specified side in stopPrice priority and FIFO
     * arrival order.
     *
     * @param side BUY or SELL
     * @return unmodifiable list of stop orders
     */
    public List<Order> getStopOrders(OrderSide side) {
        if (side == null) {
            throw new IllegalArgumentException("side must not be null");
        }
        List<Order> result = new ArrayList<>();
        Long2ObjectRBTreeMap<StopBucket> heapSide = heapSide(side);
        for (StopBucket bucket : heapSide.values()) {
            Order curr = bucket.head;
            while (curr != null) {
                result.add(curr);
                curr = curr.next;
            }
        }
        return Collections.unmodifiableList(result);
    }

    /** Clears all stop orders and resets volumes to 0. */
    public void clear() {
        this.stopBids.clear();
        this.stopAsks.clear();
        this.ordersById.clear();
        this.totalBidVolume = 0L;
        this.totalAskVolume = 0L;
        this.tempBids.clear();
        this.tempAsks.clear();
    }
}
