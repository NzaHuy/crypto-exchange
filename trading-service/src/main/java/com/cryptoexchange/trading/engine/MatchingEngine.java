package com.cryptoexchange.trading.engine;

import com.cryptoexchange.common.enums.OrderSide;
import com.cryptoexchange.common.enums.OrderStatus;
import com.cryptoexchange.common.enums.TimeInForce;
import com.cryptoexchange.common.event.TradeExecutedEvent;
import com.cryptoexchange.common.event.TradeParticipant;
import com.cryptoexchange.common.model.Asset;
import com.cryptoexchange.common.model.Symbol;
import com.cryptoexchange.common.util.FixedPoint;
import com.cryptoexchange.trading.orderbook.Order;
import com.cryptoexchange.trading.orderbook.OrderBook;
import com.github.f4b6a3.uuid.UuidCreator;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Deterministic single-threaded matching engine per trading pair using price-time priority.
 *
 * <p>Matches aggressive incoming taker limit orders against resting maker orders, executes trades
 * at the resting maker's price, enforces Self-Trade Prevention (CANCEL_MAKER), assesses 0.1%
 * ceiling fees on received assets, and calculates excess quote hold releases for buyer price
 * improvement.
 */
public final class MatchingEngine {

    public static final long DEFAULT_SLIPPAGE_BPS = 500L; // 5.00%
    public static final long BPS_DIVISOR = 10_000L;

    private final Symbol symbol;
    private final OrderBook orderBook;
    private final long slippageBps;
    private long tradeSequence;

    /**
     * Constructs a matching engine for a trading pair with initial trade sequence 0 and default 5%
     * slippage collar.
     *
     * @param symbol trading pair symbol
     * @param orderBook resting order book
     */
    public MatchingEngine(Symbol symbol, OrderBook orderBook) {
        this(symbol, orderBook, 0L, DEFAULT_SLIPPAGE_BPS);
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
        this(symbol, orderBook, initialTradeSequence, DEFAULT_SLIPPAGE_BPS);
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
        this.symbol = Objects.requireNonNull(symbol, "symbol must not be null");
        this.orderBook = Objects.requireNonNull(orderBook, "orderBook must not be null");
        if (!symbol.equals(orderBook.getSymbol())) {
            throw new IllegalArgumentException(
                    "OrderBook symbol "
                            + orderBook.getSymbol()
                            + " does not match engine symbol "
                            + symbol);
        }
        if (initialTradeSequence < 0) {
            throw new IllegalArgumentException(
                    "initialTradeSequence must not be negative: " + initialTradeSequence);
        }
        if (slippageBps < 1 || slippageBps > 5000) {
            throw new IllegalArgumentException(
                    "slippageBps must be between 1 and 5000 (0.01% - 50%), got: " + slippageBps);
        }
        this.tradeSequence = initialTradeSequence;
        this.slippageBps = slippageBps;
    }

    public Symbol getSymbol() {
        return symbol;
    }

    OrderBook getOrderBook() {
        return orderBook;
    }

    public long getTradeSequence() {
        return tradeSequence;
    }

    public long getSlippageBps() {
        return slippageBps;
    }

    /**
     * Processes an incoming taker order against the resting order book.
     *
     * @param takerOrder incoming taker order to match
     * @return immutable MatchResult containing emitted trades, cancelled makers, and resting state
     */
    public MatchResult processOrder(Order takerOrder) {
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
        if (!takerOrder.isLimit() && !takerOrder.isMarket()) {
            throw new IllegalArgumentException(
                    "Only LIMIT and MARKET orders are supported in matching engine, got: "
                            + takerOrder.getType());
        }
        if (takerOrder.isMarket() && takerOrder.getTimeInForce() != TimeInForce.IOC) {
            throw new IllegalArgumentException(
                    "MARKET orders must have IOC time-in-force, got: "
                            + takerOrder.getTimeInForce());
        }
        if (takerOrder.getStatus() != OrderStatus.PENDING_NEW
                && takerOrder.getStatus() != OrderStatus.NEW) {
            throw new IllegalArgumentException(
                    "Incoming order must have PENDING_NEW or NEW status, got: "
                            + takerOrder.getStatus());
        }

        // FOK (Fill-Or-Kill) Two-Phase Pre-Check: reject upfront if opposing liquidity is
        // insufficient
        if (takerOrder.getTimeInForce() == TimeInForce.FOK
                && !orderBook.hasSufficientLiquidity(takerOrder)) {
            takerOrder.setStatus(OrderStatus.REJECTED);
            return new MatchResult(takerOrder, List.of(), List.of(), false);
        }

        long effectiveLimitPrice;
        if (takerOrder.isMarket()) {
            Order bestOpposingMaker = orderBook.peekBestMaker(takerOrder.getSide());
            if (bestOpposingMaker == null) {
                takerOrder.setStatus(OrderStatus.REJECTED);
                return new MatchResult(takerOrder, List.of(), List.of(), false);
            }
            long bestOpposingPrice = bestOpposingMaker.getPrice();
            long slippageDelta = (bestOpposingPrice * slippageBps) / BPS_DIVISOR;
            if (takerOrder.getSide() == OrderSide.BUY) {
                effectiveLimitPrice = bestOpposingPrice + slippageDelta;
            } else {
                effectiveLimitPrice = Math.max(1L, bestOpposingPrice - slippageDelta);
            }
        } else {
            effectiveLimitPrice = takerOrder.getPrice();
        }

        List<TradeExecutedEvent> trades = new ArrayList<>();
        List<Order> cancelledMakers = new ArrayList<>();

        while (takerOrder.getRemainingQuantity() > 0) {
            Order maker = orderBook.peekBestMaker(takerOrder.getSide());
            if (maker == null) {
                break;
            }

            // Price crossing / collar check: Buy must be <= effectiveLimitPrice, Sell must be >=
            // effectiveLimitPrice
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
                }
                continue;
            }

            long matchedQuantity =
                    Math.min(takerOrder.getRemainingQuantity(), maker.getRemainingQuantity());
            long executionPrice = maker.getPrice(); // Maker price priority

            // Fee calculation (0.1% ceiling to avoid zero-fee dust exploit)
            // Buyer receives base asset, seller receives quote asset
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
            UUID eventId = UUID.randomUUID();
            UUID tradeId = UuidCreator.getTimeOrderedEpoch();
            Instant tradeTimestamp =
                    (takerOrder.getTimestamp() > 0)
                            ? Instant.ofEpochMilli(takerOrder.getTimestamp())
                            : Instant.now();

            TradeExecutedEvent tradeEvent =
                    new TradeExecutedEvent(
                            eventId,
                            tradeTimestamp,
                            null,
                            tradeId,
                            this.symbol,
                            execPriceBd,
                            matchedQtyBd,
                            this.tradeSequence,
                            makerParticipant,
                            takerParticipant);
            trades.add(tradeEvent);
        }

        boolean restedOnBook = handlePostMatchRemainder(takerOrder);
        return new MatchResult(takerOrder, trades, cancelledMakers, restedOnBook);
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
                if (takerOrder.getStatus() == OrderStatus.PENDING_NEW) {
                    takerOrder.setStatus(OrderStatus.NEW);
                }
                orderBook.addRestingOrder(takerOrder);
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
}
