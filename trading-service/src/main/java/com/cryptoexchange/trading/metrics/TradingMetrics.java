package com.cryptoexchange.trading.metrics;

import com.cryptoexchange.common.enums.OrderSide;
import com.cryptoexchange.common.enums.OrderType;
import com.cryptoexchange.common.event.TradeExecutedEvent;
import com.cryptoexchange.common.model.Symbol;
import com.cryptoexchange.common.util.FixedPoint;
import com.cryptoexchange.trading.orderbook.OrderBook;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import org.springframework.stereotype.Component;

/**
 * Centralized Micrometer metrics facade for Trading Service.
 *
 * <p>Exposes custom counters, timers, and lock-free order book gauges at {@code
 * /actuator/prometheus}. Counter names omit the {@code .total} suffix to match service conventions
 * while Prometheus automatically exports them with {@code _total}. Order book gauges read from an
 * immutable {@code volatile} snapshot updated on the matching engine thread so concurrent scrapes
 * never touch the non-thread-safe {@link OrderBook} structures.
 */
@Component
public class TradingMetrics {

    public static final String METRIC_ORDERS_CREATED = "trading.orders.created";
    public static final String METRIC_TRADES_EXECUTED = "trading.trades.executed";
    public static final String METRIC_VOLUME = "trading.volume";
    public static final String METRIC_MATCHING_DURATION = "trading.order.matching.duration";
    public static final String METRIC_ORDERBOOK_DEPTH = "trading.orderbook.depth";
    public static final String METRIC_ORDERBOOK_SPREAD = "trading.orderbook.spread";

    public static final String TAG_SYMBOL = "symbol";
    public static final String TAG_SIDE = "side";
    public static final String TAG_TYPE = "type";
    public static final String TAG_MAKER_SIDE = "maker_side";
    public static final String TAG_RESULT = "result";

    public static final String RESULT_ERROR = "ERROR";

    private static final Duration[] MATCHING_DURATION_SLOS = {
        Duration.ofNanos(50_000L),
        Duration.ofNanos(100_000L),
        Duration.ofNanos(250_000L),
        Duration.ofNanos(500_000L),
        Duration.ofMillis(1L),
        Duration.ofMillis(2L),
        Duration.ofMillis(5L),
        Duration.ofMillis(10L),
        Duration.ofMillis(50L),
        Duration.ofMillis(100L)
    };

    private final MeterRegistry meterRegistry;
    private final ConcurrentHashMap<OrderCreatedKey, Counter> orderCreatedCounters =
            new ConcurrentHashMap<>();
    private final ConcurrentHashMap<TradeExecutedKey, Counter> tradeExecutedCounters =
            new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Counter> volumeCounters = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<MatchingDurationKey, Timer> matchingDurationTimers =
            new ConcurrentHashMap<>();
    private final ConcurrentHashMap<Symbol, OrderBookGaugeState> orderBookGauges =
            new ConcurrentHashMap<>();

    public TradingMetrics(Optional<MeterRegistry> meterRegistry) {
        this.meterRegistry =
                Objects.requireNonNull(meterRegistry, "meterRegistry must not be null")
                        .orElse(null);
    }

    /** Records an order persisted and accepted into the placement pipeline. */
    public void recordOrderCreated(Symbol symbol, OrderSide side, OrderType type) {
        if (meterRegistry == null || symbol == null || side == null || type == null) {
            return;
        }
        OrderCreatedKey key = new OrderCreatedKey(symbol.value(), side.name(), type.name());
        Counter counter =
                orderCreatedCounters.computeIfAbsent(
                        key,
                        k ->
                                Counter.builder(METRIC_ORDERS_CREATED)
                                        .description("Total number of orders created")
                                        .tags(
                                                TAG_SYMBOL, k.symbol(),
                                                TAG_SIDE, k.side(),
                                                TAG_TYPE, k.type())
                                        .register(meterRegistry));
        counter.increment();
    }

    /** Records a list of executed trades (count by maker side and quote-asset volume). */
    public void recordTrades(List<TradeExecutedEvent> trades) {
        if (meterRegistry == null || trades == null || trades.isEmpty()) {
            return;
        }
        for (TradeExecutedEvent trade : trades) {
            recordTrade(trade);
        }
    }

    /** Records a single executed trade (count by maker side and quote-asset notional volume). */
    public void recordTrade(TradeExecutedEvent trade) {
        if (meterRegistry == null || trade == null) {
            return;
        }
        String symbolValue = trade.symbol().value();
        String makerSide = trade.maker().side().name();

        TradeExecutedKey tradeKey = new TradeExecutedKey(symbolValue, makerSide);
        Counter tradeCounter =
                tradeExecutedCounters.computeIfAbsent(
                        tradeKey,
                        k ->
                                Counter.builder(METRIC_TRADES_EXECUTED)
                                        .description("Total number of trades executed")
                                        .tags(TAG_SYMBOL, k.symbol(), TAG_MAKER_SIDE, k.makerSide())
                                        .register(meterRegistry));
        tradeCounter.increment();

        double quoteNotional = trade.price().multiply(trade.quantity()).doubleValue();
        if (quoteNotional > 0.0 && Double.isFinite(quoteNotional)) {
            Counter volumeCounter =
                    volumeCounters.computeIfAbsent(
                            symbolValue,
                            s ->
                                    Counter.builder(METRIC_VOLUME)
                                            .description(
                                                    "Total traded volume denominated in quote asset")
                                            .tags(TAG_SYMBOL, s)
                                            .register(meterRegistry));
            volumeCounter.increment(quoteNotional);
        }
    }

    /** Records pure in-memory order matching latency for a processed order command. */
    public void recordMatchingDuration(Symbol symbol, String result, long durationNanos) {
        if (meterRegistry == null || symbol == null || result == null) {
            return;
        }
        long safeNanos = Math.max(0L, durationNanos);
        MatchingDurationKey key = new MatchingDurationKey(symbol.value(), result);
        Timer timer =
                matchingDurationTimers.computeIfAbsent(
                        key,
                        k ->
                                Timer.builder(METRIC_MATCHING_DURATION)
                                        .description("In-memory order matching engine latency")
                                        .tags(TAG_SYMBOL, k.symbol(), TAG_RESULT, k.result())
                                        .publishPercentileHistogram(true)
                                        .serviceLevelObjectives(MATCHING_DURATION_SLOS)
                                        .register(meterRegistry));
        timer.record(safeNanos, TimeUnit.NANOSECONDS);
    }

    /**
     * Publishes an immutable lock-free snapshot of the order book's resting price-level depth and
     * quote-asset bid-ask spread, lazily registering gauges for the symbol.
     */
    public void updateOrderBookMetrics(Symbol symbol, OrderBook orderBook) {
        if (orderBook == null) {
            return;
        }
        updateOrderBookMetrics(
                symbol,
                orderBook.bidLevelsCount(),
                orderBook.askLevelsCount(),
                orderBook.getBestBid(),
                orderBook.getBestAsk());
    }

    /**
     * Publishes an immutable lock-free snapshot of resting price-level depth and quote-asset
     * bid-ask spread using fixed-point 10^8 best bid/ask prices, lazily registering gauges for the
     * symbol.
     */
    public void updateOrderBookMetrics(
            Symbol symbol, int bidLevels, int askLevels, long bestBid, long bestAsk) {
        if (meterRegistry == null || symbol == null) {
            return;
        }
        double spread =
                (bestBid > 0L && bestAsk > 0L && bestAsk >= bestBid)
                        ? ((double) (bestAsk - bestBid)) / FixedPoint.SCALE
                        : Double.NaN;

        BookMetricsSnapshot snapshot = new BookMetricsSnapshot(bidLevels, askLevels, spread);
        OrderBookGaugeState state =
                orderBookGauges.computeIfAbsent(symbol, this::registerOrderBookGauges);
        state.update(snapshot);
    }

    /**
     * Deregisters order book depth and spread gauges for a symbol (e.g., when its Kafka partition
     * is revoked from this instance during a rebalance).
     */
    public void removeOrderBookMetrics(Symbol symbol) {
        if (meterRegistry == null || symbol == null) {
            return;
        }
        OrderBookGaugeState removed = orderBookGauges.remove(symbol);
        if (removed != null) {
            meterRegistry.remove(removed.buyDepthGauge);
            meterRegistry.remove(removed.sellDepthGauge);
            meterRegistry.remove(removed.spreadGauge);
        }
    }

    private OrderBookGaugeState registerOrderBookGauges(Symbol symbol) {
        String symbolValue = symbol.value();
        OrderBookGaugeState state = new OrderBookGaugeState();
        Gauge buyDepthGauge =
                Gauge.builder(METRIC_ORDERBOOK_DEPTH, state, s -> s.snapshot().bidLevels())
                        .description("Number of resting price levels on the order book")
                        .tags(TAG_SYMBOL, symbolValue, TAG_SIDE, OrderSide.BUY.name())
                        .register(meterRegistry);
        Gauge sellDepthGauge =
                Gauge.builder(METRIC_ORDERBOOK_DEPTH, state, s -> s.snapshot().askLevels())
                        .description("Number of resting price levels on the order book")
                        .tags(TAG_SYMBOL, symbolValue, TAG_SIDE, OrderSide.SELL.name())
                        .register(meterRegistry);
        Gauge spreadGauge =
                Gauge.builder(METRIC_ORDERBOOK_SPREAD, state, s -> s.snapshot().spread())
                        .description("Absolute bid-ask spread in quote asset (NaN if empty)")
                        .tags(TAG_SYMBOL, symbolValue)
                        .register(meterRegistry);
        state.attachGauges(buyDepthGauge, sellDepthGauge, spreadGauge);
        return state;
    }

    private record OrderCreatedKey(String symbol, String side, String type) {}

    private record TradeExecutedKey(String symbol, String makerSide) {}

    private record MatchingDurationKey(String symbol, String result) {}

    private record BookMetricsSnapshot(int bidLevels, int askLevels, double spread) {
        static final BookMetricsSnapshot EMPTY = new BookMetricsSnapshot(0, 0, Double.NaN);
    }

    private static final class OrderBookGaugeState {
        private volatile BookMetricsSnapshot snapshot = BookMetricsSnapshot.EMPTY;
        private Gauge buyDepthGauge;
        private Gauge sellDepthGauge;
        private Gauge spreadGauge;

        BookMetricsSnapshot snapshot() {
            return snapshot;
        }

        void update(BookMetricsSnapshot next) {
            this.snapshot = next;
        }

        void attachGauges(Gauge buyDepthGauge, Gauge sellDepthGauge, Gauge spreadGauge) {
            this.buyDepthGauge = buyDepthGauge;
            this.sellDepthGauge = sellDepthGauge;
            this.spreadGauge = spreadGauge;
        }
    }
}
