package com.cryptoexchange.trading.engine;

import com.cryptoexchange.common.enums.OrderSide;
import com.cryptoexchange.common.enums.OrderStatus;
import com.cryptoexchange.common.enums.TimeInForce;
import com.cryptoexchange.common.event.OrderTriggeredEvent;
import com.cryptoexchange.common.event.TradeExecutedEvent;
import com.cryptoexchange.common.event.TradeParticipant;
import com.cryptoexchange.common.model.Asset;
import com.cryptoexchange.common.model.Symbol;
import com.cryptoexchange.common.util.FixedPoint;
import com.cryptoexchange.trading.orderbook.Order;
import com.cryptoexchange.trading.orderbook.OrderBook;
import com.cryptoexchange.trading.orderbook.OrderBookDepth;
import com.cryptoexchange.trading.orderbook.StopOrderBook;
import com.cryptoexchange.trading.snapshot.MatchingEngineSnapshot;
import com.cryptoexchange.trading.snapshot.RestingOrderDto;
import it.unimi.dsi.fastutil.objects.Object2LongOpenHashMap;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * Deterministic single-threaded matching engine per trading pair using price-time priority.
 *
 * <p>Matches aggressive incoming taker limit and market orders against resting maker orders,
 * executes trades at the resting maker's price, enforces Self-Trade Prevention (CANCEL_MAKER),
 * assesses 0.1% ceiling fees on received assets, and calculates excess quote hold releases for
 * buyer price improvement.
 *
 * <p>Manages conditional stop-limit orders via {@link StopOrderBook}. After trades update the Last
 * Traded Price (LTP), evaluates crossing stop orders, triggers them in price-time priority,
 * converts them to standard limit orders, and processes them through the matching pipeline via an
 * iterative cascade loop bounded by {@link #DEFAULT_MAX_TRIGGER_CASCADE}.
 */
public final class MatchingEngine {

    public static final long DEFAULT_SLIPPAGE_BPS = 500L; // 5.00%
    public static final long BPS_DIVISOR = 10_000L;
    public static final int DEFAULT_MAX_TRIGGER_CASCADE = 1000;

    private final Symbol symbol;
    private final OrderBook orderBook;
    private final StopOrderBook stopOrderBook;
    private final long slippageBps;
    private final int maxTriggerCascade;
    private long tradeSequence;
    private long orderSequence;
    private long lastTradedPrice;
    private long lastEventTimestamp;
    private final Object2LongOpenHashMap<UUID> externalOrderIdToInternalId =
            new Object2LongOpenHashMap<>();
    private final ArrayDeque<Order> triggerQueue = new ArrayDeque<>();

    /**
     * Constructs a matching engine for a trading pair with initial trade sequence 0, LTP 0, and
     * default 5% slippage collar.
     *
     * @param symbol trading pair symbol
     * @param orderBook resting order book
     */
    public MatchingEngine(Symbol symbol, OrderBook orderBook) {
        this(symbol, orderBook, 0L, 0L, DEFAULT_SLIPPAGE_BPS);
    }

    /**
     * Constructs a matching engine with an explicit initial trade sequence and default 5% slippage
     * collar.
     *
     * @param symbol trading pair symbol
     * @param orderBook resting order book
     * @param initialTradeSequence last known trade sequence number
     */
    public MatchingEngine(Symbol symbol, OrderBook orderBook, long initialTradeSequence) {
        this(symbol, orderBook, initialTradeSequence, 0L, DEFAULT_SLIPPAGE_BPS);
    }

    /**
     * Constructs a matching engine with an explicit initial trade sequence and configurable
     * slippage collar.
     *
     * @param symbol trading pair symbol
     * @param orderBook resting order book
     * @param initialTradeSequence last known trade sequence number
     * @param slippageBps slippage collar tolerance in basis points (1 to 5000 bps, 0.01% to 50%)
     */
    public MatchingEngine(
            Symbol symbol, OrderBook orderBook, long initialTradeSequence, long slippageBps) {
        this(symbol, orderBook, initialTradeSequence, 0L, slippageBps);
    }

    /**
     * Constructs a matching engine with an explicit initial trade sequence, initial LTP, and
     * configurable slippage collar.
     *
     * @param symbol trading pair symbol
     * @param orderBook resting order book
     * @param initialTradeSequence last known trade sequence number
     * @param initialLastTradedPrice last known execution price
     * @param slippageBps slippage collar tolerance in basis points (1 to 5000 bps, 0.01% to 50%)
     */
    public MatchingEngine(
            Symbol symbol,
            OrderBook orderBook,
            long initialTradeSequence,
            long initialLastTradedPrice,
            long slippageBps) {
        this(
                symbol,
                orderBook,
                new StopOrderBook(symbol),
                initialTradeSequence,
                initialLastTradedPrice,
                slippageBps,
                DEFAULT_MAX_TRIGGER_CASCADE);
    }

    /**
     * Fully configurable constructor for matching engine with default order sequence 0.
     *
     * @param symbol trading pair symbol
     * @param orderBook resting order book
     * @param stopOrderBook conditional stop order storage
     * @param initialTradeSequence last known trade sequence number
     * @param initialLastTradedPrice last known execution price
     * @param slippageBps slippage collar tolerance in basis points (1 to 5000 bps, 0.01% to 50%)
     * @param maxTriggerCascade maximum allowed cascade trigger loop iterations
     */
    public MatchingEngine(
            Symbol symbol,
            OrderBook orderBook,
            StopOrderBook stopOrderBook,
            long initialTradeSequence,
            long initialLastTradedPrice,
            long slippageBps,
            int maxTriggerCascade) {
        this(
                symbol,
                orderBook,
                stopOrderBook,
                initialTradeSequence,
                0L,
                initialLastTradedPrice,
                slippageBps,
                maxTriggerCascade);
    }

    /**
     * Fully configurable constructor for matching engine including order sequence.
     *
     * @param symbol trading pair symbol
     * @param orderBook resting order book
     * @param stopOrderBook conditional stop order storage
     * @param initialTradeSequence last known trade sequence number
     * @param initialOrderSequence last known order sequence number
     * @param initialLastTradedPrice last known execution price
     * @param slippageBps slippage collar tolerance in basis points (1 to 5000 bps, 0.01% to 50%)
     * @param maxTriggerCascade maximum allowed cascade trigger loop iterations
     */
    public MatchingEngine(
            Symbol symbol,
            OrderBook orderBook,
            StopOrderBook stopOrderBook,
            long initialTradeSequence,
            long initialOrderSequence,
            long initialLastTradedPrice,
            long slippageBps,
            int maxTriggerCascade) {
        this.symbol = Objects.requireNonNull(symbol, "symbol must not be null");
        this.orderBook = Objects.requireNonNull(orderBook, "orderBook must not be null");
        this.stopOrderBook =
                Objects.requireNonNull(stopOrderBook, "stopOrderBook must not be null");
        if (!symbol.equals(orderBook.getSymbol())) {
            throw new IllegalArgumentException(
                    "OrderBook symbol "
                            + orderBook.getSymbol()
                            + " does not match engine symbol "
                            + symbol);
        }
        if (!symbol.equals(stopOrderBook.getSymbol())) {
            throw new IllegalArgumentException(
                    "StopOrderBook symbol "
                            + stopOrderBook.getSymbol()
                            + " does not match engine symbol "
                            + symbol);
        }
        if (initialTradeSequence < 0) {
            throw new IllegalArgumentException(
                    "initialTradeSequence must not be negative: " + initialTradeSequence);
        }
        if (initialOrderSequence < 0) {
            throw new IllegalArgumentException(
                    "initialOrderSequence must not be negative: " + initialOrderSequence);
        }
        if (initialLastTradedPrice < 0) {
            throw new IllegalArgumentException(
                    "initialLastTradedPrice must not be negative: " + initialLastTradedPrice);
        }
        if (slippageBps < 1 || slippageBps > 5000) {
            throw new IllegalArgumentException(
                    "slippageBps must be between 1 and 5000 (0.01% - 50%), got: " + slippageBps);
        }
        if (maxTriggerCascade < 1) {
            throw new IllegalArgumentException(
                    "maxTriggerCascade must be positive, got: " + maxTriggerCascade);
        }
        this.tradeSequence = initialTradeSequence;
        this.orderSequence = initialOrderSequence;
        this.lastTradedPrice = initialLastTradedPrice;
        this.slippageBps = slippageBps;
        this.externalOrderIdToInternalId.defaultReturnValue(-1L);
        this.maxTriggerCascade = maxTriggerCascade;
    }

    public Symbol getSymbol() {
        return symbol;
    }

    OrderBook getOrderBook() {
        return orderBook;
    }

    /**
     * Returns an aggregated snapshot of the resting bid and ask depth up to {@code maxLevels} price
     * levels per side.
     */
    public OrderBookDepth getDepth(int maxLevels) {
        return orderBook.getDepth(maxLevels);
    }

    /** Number of discrete resting bid price levels in the active order book. */
    public int getBidLevelsCount() {
        return orderBook.bidLevelsCount();
    }

    /** Number of discrete resting ask price levels in the active order book. */
    public int getAskLevelsCount() {
        return orderBook.askLevelsCount();
    }

    /** Best resting bid price in fixed-point 10^8 scale, or 0 if no bids rest on the book. */
    public long getBestBid() {
        return orderBook.getBestBid();
    }

    /** Best resting ask price in fixed-point 10^8 scale, or 0 if no asks rest on the book. */
    public long getBestAsk() {
        return orderBook.getBestAsk();
    }

    StopOrderBook getStopOrderBook() {
        return stopOrderBook;
    }

    public long getTradeSequence() {
        return tradeSequence;
    }

    public long getOrderSequence() {
        return orderSequence;
    }

    public long nextOrderSequence() {
        return ++orderSequence;
    }

    public long getLastTradedPrice() {
        return lastTradedPrice;
    }

    public long getSlippageBps() {
        return slippageBps;
    }

    public int getMaxTriggerCascade() {
        return maxTriggerCascade;
    }

    /**
     * Processes an incoming order (LIMIT, MARKET, or conditional STOP_LIMIT) against the engine.
     *
     * <p>If the order is a conditional STOP_LIMIT:
     *
     * <ul>
     *   <li>Verifies it has UNTRIGGERED status.
     *   <li>If LTP > 0, validates that the stop condition is not already satisfied upfront (rejects
     *       immediate triggers).
     *   <li>Stores the order in the {@link StopOrderBook}.
     * </ul>
     *
     * <p>If the order is an active LIMIT or MARKET order:
     *
     * <ul>
     *   <li>Matches against opposing maker orders in the resting {@link OrderBook}.
     *   <li>Updates LTP after trade executions.
     *   <li>Drains and processes any conditional stop orders whose trigger conditions are
     *       satisfied, converting them to standard LIMIT orders and matching them in an iterative
     *       queue loop.
     * </ul>
     *
     * @param takerOrder incoming order to process
     * @return immutable MatchResult containing emitted trades, cancelled makers, triggered events,
     *     and resting state
     */
    public MatchResult processOrder(Order takerOrder) {
        return processOrder(takerOrder, null);
    }

    /**
     * Processes an incoming order with an explicit distributed trace identifier propagated into
     * emitted {@link TradeExecutedEvent} and {@link OrderTriggeredEvent} records.
     *
     * @param takerOrder incoming order to process
     * @param traceId optional trace identifier from the originating command
     * @return immutable MatchResult containing emitted trades, cancelled makers, triggered events,
     *     and resting state
     */
    public MatchResult processOrder(Order takerOrder, String traceId) {
        if (takerOrder == null) {
            throw new IllegalArgumentException("takerOrder must not be null");
        }
        if (!this.symbol.equals(takerOrder.getSymbol())) {
            throw new IllegalArgumentException(
                    "Order symbol "
                            + takerOrder.getSymbol()
                            + " does not match engine symbol "
                            + this.symbol);
        }
        if (takerOrder.getTimestamp() > this.lastEventTimestamp) {
            this.lastEventTimestamp = takerOrder.getTimestamp();
        }

        // Handle conditional STOP_LIMIT placement
        if (takerOrder.isStopLimit()) {
            if (takerOrder.getStatus() != OrderStatus.UNTRIGGERED) {
                throw new IllegalArgumentException(
                        "Incoming STOP_LIMIT order must have UNTRIGGERED status, got: "
                                + takerOrder.getStatus());
            }
            if (lastTradedPrice > 0 && takerOrder.isTriggeredBy(lastTradedPrice)) {
                String sideStr = (takerOrder.getSide() == OrderSide.BUY) ? "Stop-buy" : "Stop-sell";
                throw new IllegalArgumentException(
                        sideStr
                                + " price "
                                + takerOrder.getStopPrice()
                                + " would trigger immediately against current LTP "
                                + lastTradedPrice);
            }
            stopOrderBook.addStopOrder(takerOrder);
            externalOrderIdToInternalId.put(
                    takerOrder.getExternalOrderId(), takerOrder.getOrderId());
            return new MatchResult(takerOrder, List.of(), List.of(), List.of(), false);
        }

        if (!takerOrder.isLimit() && !takerOrder.isMarket()) {
            throw new IllegalArgumentException(
                    "Only LIMIT, MARKET, and STOP_LIMIT orders are supported in matching engine, got: "
                            + takerOrder.getType());
        }

        List<TradeExecutedEvent> trades = new ArrayList<>();
        List<Order> cancelledMakers = new ArrayList<>();
        List<OrderTriggeredEvent> triggeredEvents = new ArrayList<>();
        List<Order> terminatedTriggeredOrders = new ArrayList<>();

        triggerQueue.clear();

        boolean restedOnBook = matchActiveOrder(takerOrder, trades, cancelledMakers, traceId);

        // Iterative trigger cascade loop
        int cascadeCount = 0;
        while (!triggerQueue.isEmpty()) {
            if (++cascadeCount > maxTriggerCascade) {
                triggerQueue.clear();
                throw new IllegalStateException(
                        "Exceeded maximum trigger cascade depth: " + maxTriggerCascade);
            }
            Order triggered = triggerQueue.pollFirst();
            triggered.convertToLimit();
            Instant triggerInstant =
                    (triggered.getTriggerTimestamp() != null)
                            ? triggered.getTriggerTimestamp()
                            : ((triggered.getTimestamp() > 0)
                                    ? Instant.ofEpochMilli(triggered.getTimestamp())
                                    : Instant.EPOCH);
            triggeredEvents.add(createOrderTriggeredEvent(triggered, triggerInstant, traceId));

            matchActiveOrder(triggered, trades, cancelledMakers, traceId);
            if (triggered.getStatus() == OrderStatus.EXPIRED
                    || triggered.getStatus() == OrderStatus.REJECTED) {
                terminatedTriggeredOrders.add(triggered);
            }
        }

        return new MatchResult(
                takerOrder,
                trades,
                cancelledMakers,
                triggeredEvents,
                restedOnBook,
                terminatedTriggeredOrders);
    }

    /**
     * Cancels an order by orderId in either the active resting order book or the stop order book.
     *
     * @param orderId the internal ID of the order to cancel
     * @return the cancelled Order with status CANCELLED, or null if not found
     */
    public Order cancelOrder(long orderId) {
        Order activeOrder = orderBook.cancelOrder(orderId);
        if (activeOrder != null) {
            externalOrderIdToInternalId.remove(activeOrder.getExternalOrderId());
            return activeOrder;
        }
        Order stopOrder = stopOrderBook.cancelOrder(orderId);
        if (stopOrder != null) {
            externalOrderIdToInternalId.remove(stopOrder.getExternalOrderId());
            return stopOrder;
        }
        return null;
    }

    /**
     * Checks whether an order with the given external UUID is currently resting in either the
     * active order book or the stop order book.
     *
     * @param externalOrderId the external order UUID
     * @return true if the order is active or untriggered in this engine
     */
    public boolean containsOrder(UUID externalOrderId) {
        return externalOrderId != null && externalOrderIdToInternalId.containsKey(externalOrderId);
    }

    /**
     * Looks up a resting or untriggered order by external UUID without removing it.
     *
     * @param externalOrderId the external order UUID
     * @return the matching Order, or null if not found
     */
    public Order findOrder(UUID externalOrderId) {
        if (externalOrderId == null) {
            return null;
        }
        long internalOrderId = externalOrderIdToInternalId.getLong(externalOrderId);
        if (internalOrderId < 0L) {
            return null;
        }
        Order activeOrder = orderBook.getOrder(internalOrderId);
        if (activeOrder != null) {
            return activeOrder;
        }
        return stopOrderBook.getOrder(internalOrderId);
    }

    /**
     * Cancels an order by external UUID in either the active resting order book or the stop order
     * book.
     *
     * @param externalOrderId the external UUID of the order to cancel
     * @return the cancelled Order with status CANCELLED, or null if not found
     */
    public Order cancelOrder(UUID externalOrderId) {
        if (externalOrderId == null) {
            return null;
        }
        long internalOrderId = externalOrderIdToInternalId.getLong(externalOrderId);
        if (internalOrderId < 0L) {
            return null;
        }
        return cancelOrder(internalOrderId);
    }

    private void drainTriggeredOrders(Instant tradeTimestamp) {
        if (this.lastTradedPrice > 0 && !stopOrderBook.isEmpty()) {
            stopOrderBook.pollTriggeredOrders(this.lastTradedPrice, tradeTimestamp, triggerQueue);
        }
    }

    private OrderTriggeredEvent createOrderTriggeredEvent(
            Order order, Instant triggerTimestamp, String traceId) {
        UUID eventId =
                deterministicUuid(
                        "trigger-event:"
                                + order.getExternalOrderId()
                                + ":"
                                + triggerTimestamp.toEpochMilli());
        BigDecimal priceBd = FixedPoint.toBigDecimal(order.getPrice());
        BigDecimal quantityBd = FixedPoint.toBigDecimal(order.getInitialQuantity());
        BigDecimal stopPriceBd = FixedPoint.toBigDecimal(order.getStopPrice());
        return new OrderTriggeredEvent(
                eventId,
                triggerTimestamp,
                traceId,
                order.getExternalOrderId(),
                order.getUserId(),
                null,
                this.symbol,
                order.getSide(),
                priceBd,
                quantityBd,
                order.getTimeInForce(),
                stopPriceBd,
                order.getStatus());
    }

    private boolean matchActiveOrder(
            Order takerOrder,
            List<TradeExecutedEvent> trades,
            List<Order> cancelledMakers,
            String traceId) {
        if (takerOrder.isMarket() && takerOrder.getTimeInForce() != TimeInForce.IOC) {
            throw new IllegalArgumentException(
                    "MARKET orders must have IOC time-in-force, got: "
                            + takerOrder.getTimeInForce());
        }
        if (takerOrder.getStatus() != OrderStatus.PENDING_NEW
                && takerOrder.getStatus() != OrderStatus.NEW
                && takerOrder.getStatus() != OrderStatus.TRIGGERED) {
            throw new IllegalArgumentException(
                    "Incoming order must have PENDING_NEW or NEW status, got: "
                            + takerOrder.getStatus());
        }

        // FOK Two-Phase Pre-Check: reject upfront if opposing liquidity is insufficient
        if (takerOrder.getTimeInForce() == TimeInForce.FOK
                && !orderBook.hasSufficientLiquidity(takerOrder)) {
            takerOrder.setStatus(OrderStatus.REJECTED);
            return false;
        }

        long effectiveLimitPrice;
        if (takerOrder.isMarket()) {
            Order bestOpposingMaker = orderBook.peekBestMaker(takerOrder.getSide());
            if (bestOpposingMaker == null) {
                takerOrder.setStatus(OrderStatus.REJECTED);
                return false;
            }
            long bestOpposingPrice = bestOpposingMaker.getPrice();
            long slippageDelta = (bestOpposingPrice * slippageBps) / BPS_DIVISOR;
            long bound = takerOrder.getExecutionPriceBound();
            if (takerOrder.getSide() == OrderSide.BUY) {
                effectiveLimitPrice = bestOpposingPrice + slippageDelta;
                if (bound > 0L) {
                    effectiveLimitPrice = Math.min(effectiveLimitPrice, bound);
                }
            } else {
                effectiveLimitPrice = Math.max(1L, bestOpposingPrice - slippageDelta);
                if (bound > 0L) {
                    effectiveLimitPrice = Math.max(effectiveLimitPrice, bound);
                }
            }
        } else {
            effectiveLimitPrice = takerOrder.getPrice();
        }

        while (takerOrder.getRemainingQuantity() > 0) {
            Order maker = orderBook.peekBestMaker(takerOrder.getSide());
            if (maker == null) {
                break;
            }

            // Price crossing / collar check
            if (takerOrder.getSide() == OrderSide.BUY && maker.getPrice() > effectiveLimitPrice) {
                break;
            }
            if (takerOrder.getSide() == OrderSide.SELL && maker.getPrice() < effectiveLimitPrice) {
                break;
            }

            // Self-Trade Prevention (STP: CANCEL_MAKER)
            if (maker.getUserId().equals(takerOrder.getUserId())) {
                Order cancelled = orderBook.cancelOrder(maker.getOrderId());
                if (cancelled != null) {
                    cancelledMakers.add(cancelled);
                    externalOrderIdToInternalId.remove(cancelled.getExternalOrderId());
                }
                continue;
            }

            long matchedQuantity =
                    Math.min(takerOrder.getRemainingQuantity(), maker.getRemainingQuantity());
            long executionPrice = maker.getPrice(); // Maker price priority

            long quoteAmount = FixedPoint.multiply(executionPrice, matchedQuantity);

            long buyerFeeFixed = (matchedQuantity > 0) ? (matchedQuantity + 999) / 1000 : 0L;
            long sellerFeeFixed = (quoteAmount > 0) ? (quoteAmount + 999) / 1000 : 0L;

            BigDecimal buyerFee = FixedPoint.toBigDecimal(buyerFeeFixed);
            BigDecimal sellerFee = FixedPoint.toBigDecimal(sellerFeeFixed);

            Asset baseAsset = symbol.base();
            Asset quoteAsset = symbol.quote();

            // Price improvement excess quote release for buyer taker (limit orders only)
            BigDecimal takerReleasedQuote = null;
            if (takerOrder.isLimit()
                    && takerOrder.getSide() == OrderSide.BUY
                    && takerOrder.getPrice() > executionPrice) {
                long priceDelta = takerOrder.getPrice() - executionPrice;
                long releasedFixed = FixedPoint.multiply(priceDelta, matchedQuantity);
                takerReleasedQuote = FixedPoint.toBigDecimal(releasedFixed);
            }

            // Update maker state
            boolean makerFullyFilled = (matchedQuantity == maker.getRemainingQuantity());
            if (makerFullyFilled) {
                orderBook.removeMaker(maker);
                externalOrderIdToInternalId.remove(maker.getExternalOrderId());
            } else {
                orderBook.reduceOrderVolume(maker, matchedQuantity);
            }

            // Update taker state
            takerOrder.reduceRemainingQuantity(matchedQuantity);
            if (takerOrder.getRemainingQuantity() == 0) {
                takerOrder.setStatus(OrderStatus.FILLED);
            } else {
                takerOrder.setStatus(OrderStatus.PARTIALLY_FILLED);
            }

            BigDecimal execPriceBd = FixedPoint.toBigDecimal(executionPrice);
            BigDecimal matchedQtyBd = FixedPoint.toBigDecimal(matchedQuantity);

            BigDecimal makerFee = (maker.getSide() == OrderSide.BUY) ? buyerFee : sellerFee;
            Asset makerFeeAsset = (maker.getSide() == OrderSide.BUY) ? baseAsset : quoteAsset;
            TradeParticipant makerParticipant =
                    new TradeParticipant(
                            maker.getExternalOrderId(),
                            maker.getUserId(),
                            maker.getSide(),
                            makerFee,
                            makerFeeAsset,
                            maker.getStatus(),
                            FixedPoint.toBigDecimal(maker.getFilledQuantity()),
                            FixedPoint.toBigDecimal(maker.getPrice()),
                            null);

            BigDecimal takerFee = (takerOrder.getSide() == OrderSide.BUY) ? buyerFee : sellerFee;
            Asset takerFeeAsset = (takerOrder.getSide() == OrderSide.BUY) ? baseAsset : quoteAsset;
            BigDecimal takerOrderPrice =
                    takerOrder.isMarket() ? null : FixedPoint.toBigDecimal(takerOrder.getPrice());
            TradeParticipant takerParticipant =
                    new TradeParticipant(
                            takerOrder.getExternalOrderId(),
                            takerOrder.getUserId(),
                            takerOrder.getSide(),
                            takerFee,
                            takerFeeAsset,
                            takerOrder.getStatus(),
                            FixedPoint.toBigDecimal(takerOrder.getFilledQuantity()),
                            takerOrderPrice,
                            takerReleasedQuote);

            this.tradeSequence++;
            this.lastTradedPrice = executionPrice;

            UUID eventId = deterministicUuid("trade-event:" + this.tradeSequence);
            Instant tradeTimestamp =
                    (takerOrder.getTriggerTimestamp() != null)
                            ? takerOrder.getTriggerTimestamp()
                            : ((takerOrder.getTimestamp() > 0)
                                    ? Instant.ofEpochMilli(takerOrder.getTimestamp())
                                    : Instant.EPOCH);
            UUID tradeId = deterministicTradeId(tradeTimestamp);

            TradeExecutedEvent tradeEvent =
                    new TradeExecutedEvent(
                            eventId,
                            tradeTimestamp,
                            traceId,
                            tradeId,
                            this.symbol,
                            execPriceBd,
                            matchedQtyBd,
                            this.tradeSequence,
                            makerParticipant,
                            takerParticipant);
            trades.add(tradeEvent);

            if (!stopOrderBook.isEmpty()) {
                drainTriggeredOrders(tradeTimestamp);
            }
        }

        return handlePostMatchRemainder(takerOrder);
    }

    private boolean handlePostMatchRemainder(Order takerOrder) {
        if (takerOrder.getRemainingQuantity() <= 0) {
            return false;
        }
        if (takerOrder.isMarket()) {
            if (takerOrder.getFilledQuantity() == 0L) {
                takerOrder.setStatus(OrderStatus.REJECTED);
            } else {
                takerOrder.setStatus(OrderStatus.EXPIRED);
            }
            return false;
        }
        return switch (takerOrder.getTimeInForce()) {
            case GTC -> {
                if (takerOrder.getStatus() == OrderStatus.PENDING_NEW
                        || takerOrder.getStatus() == OrderStatus.TRIGGERED) {
                    takerOrder.setStatus(OrderStatus.NEW);
                }
                orderBook.addRestingOrder(takerOrder);
                externalOrderIdToInternalId.put(
                        takerOrder.getExternalOrderId(), takerOrder.getOrderId());
                yield true;
            }
            case IOC -> {
                takerOrder.setStatus(OrderStatus.EXPIRED);
                yield false;
            }
            case FOK ->
                    throw new IllegalStateException(
                            "FOK order cannot have unfulfilled remainder after matching: "
                                    + takerOrder.getOrderId());
        };
    }

    /**
     * Generates a deterministic RFC 9562 UUID v7 from the deterministic message trade timestamp,
     * symbol, and monotonic {@code tradeSequence} for sequential database B-tree indexing without
     * wall-clock or random entropy.
     */
    private UUID deterministicTradeId(Instant tradeTimestamp) {
        long unixTsMs = Math.max(0L, tradeTimestamp.toEpochMilli()) & 0xFFFF_FFFF_FFFFL;
        UUID hashUuid = deterministicUuid("trade:" + this.tradeSequence);
        long msb = (unixTsMs << 16) | 0x7000L | (this.tradeSequence & 0x0FFFL);
        long lsb =
                (hashUuid.getLeastSignificantBits() & 0x3FFF_FFFF_FFFF_FFFFL)
                        | 0x8000_0000_0000_0000L;
        return new UUID(msb, lsb);
    }

    private UUID deterministicUuid(String suffix) {
        return UUID.nameUUIDFromBytes(
                (this.symbol.value() + ":" + suffix).getBytes(StandardCharsets.UTF_8));
    }

    /**
     * Captures a deterministic point-in-time snapshot of this matching engine state using the last
     * processed deterministic message timestamp.
     *
     * @param lastKafkaOffset the Kafka consumer offset corresponding to this state
     * @return immutable MatchingEngineSnapshot
     */
    public MatchingEngineSnapshot takeSnapshot(long lastKafkaOffset) {
        return takeSnapshot(0, lastKafkaOffset, this.lastEventTimestamp);
    }

    /**
     * Captures a deterministic point-in-time snapshot for a specific Kafka partition and offset.
     *
     * @param kafkaPartition the Kafka partition owning this symbol
     * @param lastKafkaOffset the Kafka consumer offset corresponding to this state
     * @return immutable MatchingEngineSnapshot
     */
    public MatchingEngineSnapshot takeSnapshot(int kafkaPartition, long lastKafkaOffset) {
        return takeSnapshot(kafkaPartition, lastKafkaOffset, this.lastEventTimestamp);
    }

    private MatchingEngineSnapshot takeSnapshot(
            int kafkaPartition, long lastKafkaOffset, long snapshotTimestamp) {
        List<RestingOrderDto> bids = toRestingOrderDtos(orderBook.getRestingOrders(OrderSide.BUY));
        List<RestingOrderDto> asks = toRestingOrderDtos(orderBook.getRestingOrders(OrderSide.SELL));
        List<RestingOrderDto> stopBids =
                toRestingOrderDtos(stopOrderBook.getStopOrders(OrderSide.BUY));
        List<RestingOrderDto> stopAsks =
                toRestingOrderDtos(stopOrderBook.getStopOrders(OrderSide.SELL));

        return new MatchingEngineSnapshot(
                MatchingEngineSnapshot.CURRENT_VERSION,
                this.symbol,
                snapshotTimestamp,
                kafkaPartition,
                lastKafkaOffset,
                this.tradeSequence,
                this.orderSequence,
                this.lastTradedPrice,
                bids,
                asks,
                stopBids,
                stopAsks,
                0L);
    }

    /**
     * Restores the matching engine state from an existing snapshot.
     *
     * @param snapshot snapshot to restore from
     */
    public void restoreFromSnapshot(MatchingEngineSnapshot snapshot) {
        if (snapshot == null) {
            throw new IllegalArgumentException("snapshot must not be null");
        }
        if (!this.symbol.equals(snapshot.symbol())) {
            throw new IllegalArgumentException(
                    "Snapshot symbol "
                            + snapshot.symbol()
                            + " does not match engine symbol "
                            + this.symbol);
        }

        orderBook.clear();
        stopOrderBook.clear();
        externalOrderIdToInternalId.clear();
        triggerQueue.clear();

        this.tradeSequence = snapshot.tradeSequence();
        this.orderSequence = snapshot.orderSequence();
        this.lastTradedPrice = snapshot.lastTradedPrice();
        this.lastEventTimestamp = snapshot.snapshotTimestamp();

        restoreOrders(snapshot.bids(), orderBook::restoreOrder);
        restoreOrders(snapshot.asks(), orderBook::restoreOrder);
        restoreOrders(snapshot.stopBids(), stopOrderBook::restoreOrder);
        restoreOrders(snapshot.stopAsks(), stopOrderBook::restoreOrder);
    }

    private void restoreOrders(List<RestingOrderDto> dtos, Consumer<Order> bookRestorer) {
        for (RestingOrderDto dto : dtos) {
            Order order = toOrder(dto);
            bookRestorer.accept(order);
            externalOrderIdToInternalId.put(order.getExternalOrderId(), order.getOrderId());
        }
    }

    private static List<RestingOrderDto> toRestingOrderDtos(List<Order> orders) {
        List<RestingOrderDto> dtos = new ArrayList<>(orders.size());
        for (Order order : orders) {
            dtos.add(
                    new RestingOrderDto(
                            order.getOrderId(),
                            order.getExternalOrderId(),
                            order.getUserId(),
                            order.getSymbol(),
                            order.getSide(),
                            order.getType(),
                            order.getTimeInForce(),
                            order.getPrice(),
                            order.getStopPrice(),
                            order.getInitialQuantity(),
                            order.getRemainingQuantity(),
                            order.getStatus(),
                            order.getTimestamp()));
        }
        return dtos;
    }

    private static Order toOrder(RestingOrderDto dto) {
        return Order.restore(
                dto.orderId(),
                dto.externalOrderId(),
                dto.userId(),
                dto.symbol(),
                dto.side(),
                dto.type(),
                dto.timeInForce(),
                dto.price(),
                dto.stopPrice(),
                dto.initialQuantity(),
                dto.remainingQuantity(),
                dto.status(),
                dto.timestamp());
    }
}
