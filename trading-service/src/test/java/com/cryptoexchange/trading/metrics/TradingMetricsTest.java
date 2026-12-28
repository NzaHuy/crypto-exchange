package com.cryptoexchange.trading.metrics;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import com.cryptoexchange.common.enums.OrderSide;
import com.cryptoexchange.common.enums.OrderStatus;
import com.cryptoexchange.common.enums.OrderType;
import com.cryptoexchange.common.enums.TimeInForce;
import com.cryptoexchange.common.event.TradeExecutedEvent;
import com.cryptoexchange.common.event.TradeParticipant;
import com.cryptoexchange.common.model.Symbol;
import com.cryptoexchange.common.util.FixedPoint;
import com.cryptoexchange.trading.orderbook.Order;
import com.cryptoexchange.trading.orderbook.OrderBook;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.Timer;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.micrometer.prometheusmetrics.PrometheusConfig;
import io.micrometer.prometheusmetrics.PrometheusMeterRegistry;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class TradingMetricsTest {

    private static final Symbol BTC_USDT = Symbol.of("BTC_USDT");
    private static final Symbol ETH_USDT = Symbol.of("ETH_USDT");

    @Test
    @DisplayName("recordOrderCreated increments counter with symbol, side, and type tags")
    void recordOrderCreatedIncrementsCounterWithTags() {
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        TradingMetrics metrics = new TradingMetrics(Optional.of(registry));

        metrics.recordOrderCreated(BTC_USDT, OrderSide.BUY, OrderType.LIMIT);
        metrics.recordOrderCreated(BTC_USDT, OrderSide.BUY, OrderType.LIMIT);
        metrics.recordOrderCreated(BTC_USDT, OrderSide.SELL, OrderType.MARKET);

        Counter buyLimit =
                registry.find(TradingMetrics.METRIC_ORDERS_CREATED)
                        .tag("symbol", "BTC_USDT")
                        .tag("side", "BUY")
                        .tag("type", "LIMIT")
                        .counter();
        Counter sellMarket =
                registry.find(TradingMetrics.METRIC_ORDERS_CREATED)
                        .tag("symbol", "BTC_USDT")
                        .tag("side", "SELL")
                        .tag("type", "MARKET")
                        .counter();

        assertThat(buyLimit).isNotNull();
        assertThat(buyLimit.count()).isEqualTo(2.0);
        assertThat(sellMarket).isNotNull();
        assertThat(sellMarket.count()).isEqualTo(1.0);
    }

    @Test
    @DisplayName("recordTrades increments executed counter by maker_side and quote-asset volume")
    void recordTradesIncrementsCountAndQuoteVolume() {
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        TradingMetrics metrics = new TradingMetrics(Optional.of(registry));

        TradeExecutedEvent sellMakerTrade =
                createTrade(BTC_USDT, "50000.00", "0.5", OrderSide.SELL, OrderSide.BUY);
        TradeExecutedEvent buyMakerTrade =
                createTrade(BTC_USDT, "50100.00", "0.2", OrderSide.BUY, OrderSide.SELL);

        metrics.recordTrades(List.of(sellMakerTrade, buyMakerTrade));

        Counter sellMakerCounter =
                registry.find(TradingMetrics.METRIC_TRADES_EXECUTED)
                        .tag("symbol", "BTC_USDT")
                        .tag("maker_side", "SELL")
                        .counter();
        Counter buyMakerCounter =
                registry.find(TradingMetrics.METRIC_TRADES_EXECUTED)
                        .tag("symbol", "BTC_USDT")
                        .tag("maker_side", "BUY")
                        .counter();
        Counter volumeCounter =
                registry.find(TradingMetrics.METRIC_VOLUME).tag("symbol", "BTC_USDT").counter();

        assertThat(sellMakerCounter).isNotNull();
        assertThat(sellMakerCounter.count()).isEqualTo(1.0);
        assertThat(buyMakerCounter).isNotNull();
        assertThat(buyMakerCounter.count()).isEqualTo(1.0);
        assertThat(volumeCounter).isNotNull();
        // 50000 * 0.5 + 50100 * 0.2 = 25000 + 10020 = 35020 USDT
        assertThat(volumeCounter.count()).isCloseTo(35_020.0, within(0.0001));
    }

    @Test
    @DisplayName("recordMatchingDuration records timer with symbol and result tags")
    void recordMatchingDurationRecordsTimer() {
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        TradingMetrics metrics = new TradingMetrics(Optional.of(registry));

        metrics.recordMatchingDuration(
                BTC_USDT, TradingMetrics.MatchOutcome.fromStatus(OrderStatus.FILLED), 250_000L);
        metrics.recordMatchingDuration(BTC_USDT, TradingMetrics.MatchOutcome.FILLED, 750_000L);
        metrics.recordMatchingDuration(BTC_USDT, TradingMetrics.MatchOutcome.ERROR, -100L);

        Timer filledTimer =
                registry.find(TradingMetrics.METRIC_MATCHING_DURATION)
                        .tag("symbol", "BTC_USDT")
                        .tag("result", "FILLED")
                        .timer();
        Timer errorTimer =
                registry.find(TradingMetrics.METRIC_MATCHING_DURATION)
                        .tag("symbol", "BTC_USDT")
                        .tag("result", "ERROR")
                        .timer();

        assertThat(filledTimer).isNotNull();
        assertThat(filledTimer.count()).isEqualTo(2L);
        assertThat(filledTimer.totalTime(TimeUnit.MICROSECONDS)).isCloseTo(1_000.0, within(0.1));
        assertThat(errorTimer).isNotNull();
        assertThat(errorTimer.count()).isEqualTo(1L);
        assertThat(errorTimer.totalTime(TimeUnit.NANOSECONDS)).isEqualTo(0.0);
    }

    @Test
    @DisplayName("updateOrderBookMetrics exposes price-level depth and quote-asset spread gauges")
    void updateOrderBookMetricsExposesDepthAndSpread() {
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        TradingMetrics metrics = new TradingMetrics(Optional.of(registry));
        OrderBook book = new OrderBook(BTC_USDT);

        // Empty book: depth 0, spread NaN
        metrics.updateOrderBookMetrics(BTC_USDT, book.getStats());

        Gauge buyDepth =
                registry.find(TradingMetrics.METRIC_ORDERBOOK_DEPTH)
                        .tag("symbol", "BTC_USDT")
                        .tag("side", "BUY")
                        .gauge();
        Gauge sellDepth =
                registry.find(TradingMetrics.METRIC_ORDERBOOK_DEPTH)
                        .tag("symbol", "BTC_USDT")
                        .tag("side", "SELL")
                        .gauge();
        Gauge spread =
                registry.find(TradingMetrics.METRIC_ORDERBOOK_SPREAD)
                        .tag("symbol", "BTC_USDT")
                        .gauge();

        assertThat(buyDepth).isNotNull();
        assertThat(sellDepth).isNotNull();
        assertThat(spread).isNotNull();
        assertThat(buyDepth.value()).isEqualTo(0.0);
        assertThat(sellDepth.value()).isEqualTo(0.0);
        assertThat(spread.value()).isNaN();

        // One-sided book (only bids): spread remains NaN
        book.addRestingOrder(restingLimitOrder(1L, OrderSide.BUY, "49999.50", "1.0"));
        book.addRestingOrder(restingLimitOrder(2L, OrderSide.BUY, "49999.50", "2.0"));
        book.addRestingOrder(restingLimitOrder(3L, OrderSide.BUY, "49990.00", "0.5"));
        metrics.updateOrderBookMetrics(BTC_USDT, book.getStats());

        assertThat(buyDepth.value()).isEqualTo(2.0);
        assertThat(sellDepth.value()).isEqualTo(0.0);
        assertThat(spread.value()).isNaN();

        // Both sides populated: spread = 50000.25 - 49999.50 = 0.75
        book.addRestingOrder(restingLimitOrder(4L, OrderSide.SELL, "50000.25", "1.0"));
        metrics.updateOrderBookMetrics(BTC_USDT, book.getStats());

        assertThat(buyDepth.value()).isEqualTo(2.0);
        assertThat(sellDepth.value()).isEqualTo(1.0);
        assertThat(spread.value()).isCloseTo(0.75, within(1e-8));
    }

    @Test
    @DisplayName("removeOrderBookMetrics deregisters gauges for revoked symbol")
    void removeOrderBookMetricsDeregistersGauges() {
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        TradingMetrics metrics = new TradingMetrics(Optional.of(registry));
        OrderBook book = new OrderBook(ETH_USDT);
        book.addRestingOrder(restingLimitOrder(1L, ETH_USDT, OrderSide.BUY, "3000.00", "1.0"));
        book.addRestingOrder(restingLimitOrder(2L, ETH_USDT, OrderSide.SELL, "3001.50", "1.0"));

        metrics.updateOrderBookMetrics(ETH_USDT, book.getStats());
        assertThat(
                        registry.find(TradingMetrics.METRIC_ORDERBOOK_SPREAD)
                                .tag("symbol", "ETH_USDT")
                                .gauge())
                .isNotNull();

        metrics.removeOrderBookMetrics(ETH_USDT);

        assertThat(
                        registry.find(TradingMetrics.METRIC_ORDERBOOK_DEPTH)
                                .tag("symbol", "ETH_USDT")
                                .tag("side", "BUY")
                                .gauge())
                .isNull();
        assertThat(
                        registry.find(TradingMetrics.METRIC_ORDERBOOK_DEPTH)
                                .tag("symbol", "ETH_USDT")
                                .tag("side", "SELL")
                                .gauge())
                .isNull();
        assertThat(
                        registry.find(TradingMetrics.METRIC_ORDERBOOK_SPREAD)
                                .tag("symbol", "ETH_USDT")
                                .gauge())
                .isNull();
    }

    @Test
    @DisplayName("Prometheus scrape output uses canonical Prometheus names and histogram buckets")
    void prometheusScrapeExposesExpectedMetricNamesAndHistogramBuckets() {
        PrometheusMeterRegistry registry = new PrometheusMeterRegistry(PrometheusConfig.DEFAULT);
        TradingMetrics metrics = new TradingMetrics(Optional.of(registry));

        metrics.recordOrderCreated(BTC_USDT, OrderSide.BUY, OrderType.LIMIT);
        metrics.recordTrade(
                createTrade(BTC_USDT, "60000.00", "0.1", OrderSide.SELL, OrderSide.BUY));
        metrics.recordMatchingDuration(BTC_USDT, TradingMetrics.MatchOutcome.FILLED, 200_000L);

        OrderBook book = new OrderBook(BTC_USDT);
        book.addRestingOrder(restingLimitOrder(1L, OrderSide.BUY, "59999.00", "1.0"));
        book.addRestingOrder(restingLimitOrder(2L, OrderSide.SELL, "60001.00", "1.0"));
        metrics.updateOrderBookMetrics(BTC_USDT, book.getStats());

        String scrape = registry.scrape();

        // Prometheus client 1.x strips the OpenMetrics-reserved "_created" suffix from counters,
        // exporting "trading.orders.created" as "trading_orders_total".
        assertThat(scrape)
                .contains(
                        "trading_orders_total{side=\"BUY\",symbol=\"BTC_USDT\",type=\"LIMIT\"} 1.0")
                .contains(
                        "trading_trades_executed_total{maker_side=\"SELL\",symbol=\"BTC_USDT\"} 1.0")
                .contains("trading_volume_total{symbol=\"BTC_USDT\"} 6000.0")
                .contains("trading_order_matching_duration_seconds_bucket{")
                .contains("result=\"FILLED\"")
                .contains("trading_orderbook_depth{side=\"BUY\",symbol=\"BTC_USDT\"} 1.0")
                .contains("trading_orderbook_depth{side=\"SELL\",symbol=\"BTC_USDT\"} 1.0")
                .contains("trading_orderbook_spread{symbol=\"BTC_USDT\"} 2.0");
    }

    @Test
    @DisplayName("all methods are safe no-ops when MeterRegistry is absent")
    void allMethodsAreNoOpsWhenMeterRegistryIsAbsent() {
        TradingMetrics metrics = new TradingMetrics(Optional.empty());
        OrderBook book = new OrderBook(BTC_USDT);

        metrics.recordOrderCreated(BTC_USDT, OrderSide.BUY, OrderType.LIMIT);
        metrics.recordTrades(
                List.of(createTrade(BTC_USDT, "50000.00", "0.1", OrderSide.SELL, OrderSide.BUY)));
        metrics.recordMatchingDuration(BTC_USDT, TradingMetrics.MatchOutcome.FILLED, 100_000L);
        metrics.updateOrderBookMetrics(BTC_USDT, book.getStats());
        metrics.removeOrderBookMetrics(BTC_USDT);
    }

    private static Order restingLimitOrder(
            long internalId, OrderSide side, String price, String qty) {
        return restingLimitOrder(internalId, BTC_USDT, side, price, qty);
    }

    private static Order restingLimitOrder(
            long internalId, Symbol symbol, OrderSide side, String price, String qty) {
        return new Order(
                internalId,
                UUID.randomUUID(),
                UUID.randomUUID(),
                symbol,
                side,
                OrderType.LIMIT,
                TimeInForce.GTC,
                FixedPoint.fromBigDecimal(new BigDecimal(price)),
                0L,
                FixedPoint.fromBigDecimal(new BigDecimal(qty)),
                OrderStatus.NEW,
                System.currentTimeMillis());
    }

    private static TradeExecutedEvent createTrade(
            Symbol symbol, String price, String qty, OrderSide makerSide, OrderSide takerSide) {
        BigDecimal priceBd = new BigDecimal(price);
        BigDecimal qtyBd = new BigDecimal(qty);
        TradeParticipant maker =
                new TradeParticipant(
                        UUID.randomUUID(),
                        UUID.randomUUID(),
                        makerSide,
                        BigDecimal.ZERO,
                        "USDT",
                        OrderStatus.FILLED,
                        qtyBd,
                        priceBd,
                        BigDecimal.ZERO);
        TradeParticipant taker =
                new TradeParticipant(
                        UUID.randomUUID(),
                        UUID.randomUUID(),
                        takerSide,
                        BigDecimal.ZERO,
                        "BTC",
                        OrderStatus.FILLED,
                        qtyBd,
                        priceBd,
                        BigDecimal.ZERO);
        return new TradeExecutedEvent(
                UUID.randomUUID(),
                Instant.now(),
                "trace-1",
                UUID.randomUUID(),
                symbol,
                priceBd,
                qtyBd,
                1L,
                maker,
                taker);
    }
}
