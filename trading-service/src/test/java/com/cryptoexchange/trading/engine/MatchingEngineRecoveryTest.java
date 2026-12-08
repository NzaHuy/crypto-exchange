package com.cryptoexchange.trading.engine;

import static org.assertj.core.api.Assertions.assertThat;

import com.cryptoexchange.common.enums.OrderSide;
import com.cryptoexchange.common.enums.OrderStatus;
import com.cryptoexchange.common.enums.OrderType;
import com.cryptoexchange.common.enums.TimeInForce;
import com.cryptoexchange.common.model.Symbol;
import com.cryptoexchange.trading.orderbook.Order;
import com.cryptoexchange.trading.orderbook.OrderBook;
import com.cryptoexchange.trading.orderbook.OrderBookDepth;
import com.cryptoexchange.trading.orderbook.StopOrderBook;
import com.cryptoexchange.trading.snapshot.MatchingEngineSnapshot;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class MatchingEngineRecoveryTest {

    private static final Symbol SYMBOL = Symbol.of("BTC_USDT");
    private OrderBook orderBook;
    private StopOrderBook stopOrderBook;
    private MatchingEngine engine;

    @BeforeEach
    void setUp() {
        orderBook = new OrderBook(SYMBOL);
        stopOrderBook = new StopOrderBook(SYMBOL);
        engine = new MatchingEngine(SYMBOL, orderBook, stopOrderBook, 0L, 0L, 0L, 500L, 1000);
    }

    private Order createLimitOrder(
            UUID externalOrderId,
            UUID userId,
            OrderSide side,
            long price,
            long quantity,
            long timestamp) {
        long internalId = engine.nextOrderSequence();
        return new Order(
                internalId,
                externalOrderId,
                userId,
                SYMBOL,
                side,
                OrderType.LIMIT,
                TimeInForce.GTC,
                price,
                quantity,
                OrderStatus.NEW,
                timestamp);
    }

    private Order createStopLimitOrder(
            UUID externalOrderId,
            UUID userId,
            OrderSide side,
            long price,
            long stopPrice,
            long quantity,
            long timestamp) {
        long internalId = engine.nextOrderSequence();
        return Order.stopLimit(
                internalId,
                externalOrderId,
                userId,
                SYMBOL,
                side,
                price,
                stopPrice,
                quantity,
                timestamp);
    }

    @Test
    @DisplayName(
            "process N orders -> snapshot -> clear -> restore -> verify identical state and cancellation")
    void snapshotRestorePreservesIdenticalStateAndBehavior() {
        UUID user1 = UUID.randomUUID();
        UUID user2 = UUID.randomUUID();
        UUID user3 = UUID.randomUUID();

        UUID cancelTargetExternalId = UUID.randomUUID();

        // 1. Seed resting maker orders
        engine.processOrder(
                createLimitOrder(
                        UUID.randomUUID(),
                        user1,
                        OrderSide.SELL,
                        52_000_00000000L,
                        2_00000000L,
                        1000L));
        engine.processOrder(
                createLimitOrder(
                        UUID.randomUUID(),
                        user1,
                        OrderSide.SELL,
                        51_000_00000000L,
                        1_00000000L,
                        1001L));
        engine.processOrder(
                createLimitOrder(
                        cancelTargetExternalId,
                        user2,
                        OrderSide.BUY,
                        49_000_00000000L,
                        3_00000000L,
                        1002L));
        engine.processOrder(
                createLimitOrder(
                        UUID.randomUUID(),
                        user2,
                        OrderSide.BUY,
                        48_000_00000000L,
                        5_00000000L,
                        1003L));

        // 2. Add Stop orders
        engine.processOrder(
                createStopLimitOrder(
                        UUID.randomUUID(),
                        user3,
                        OrderSide.BUY,
                        53_000_00000000L,
                        52_500_00000000L,
                        1_00000000L,
                        1004L));
        engine.processOrder(
                createStopLimitOrder(
                        UUID.randomUUID(),
                        user3,
                        OrderSide.SELL,
                        47_000_00000000L,
                        47_500_00000000L,
                        2_00000000L,
                        1005L));

        // 3. Match aggressive order causing a partial fill and trade sequence increment
        MatchResult matchResult =
                engine.processOrder(
                        createLimitOrder(
                                UUID.randomUUID(),
                                user3,
                                OrderSide.BUY,
                                51_000_00000000L,
                                50000000L,
                                1006L));
        assertThat(matchResult.trades()).hasSize(1);
        assertThat(engine.getTradeSequence()).isEqualTo(1L);
        assertThat(engine.getLastTradedPrice()).isEqualTo(51_000_00000000L);

        // 4. Capture snapshot
        MatchingEngineSnapshot snapshot = engine.takeSnapshot(100L);
        assertThat(snapshot.lastKafkaOffset()).isEqualTo(100L);
        assertThat(snapshot.tradeSequence()).isEqualTo(1L);
        assertThat(snapshot.lastTradedPrice()).isEqualTo(51_000_00000000L);
        assertThat(snapshot.bids()).hasSize(2);
        assertThat(snapshot.asks()).hasSize(2);
        assertThat(snapshot.stopBids()).hasSize(1);
        assertThat(snapshot.stopAsks()).hasSize(1);

        OrderBookDepth depthBefore = orderBook.getDepth(10);

        // 5. Create fresh engine and restore from snapshot
        OrderBook freshOrderBook = new OrderBook(SYMBOL);
        StopOrderBook freshStopBook = new StopOrderBook(SYMBOL);
        MatchingEngine restoredEngine =
                new MatchingEngine(SYMBOL, freshOrderBook, freshStopBook, 0L, 0L, 0L, 500L, 1000);

        restoredEngine.restoreFromSnapshot(snapshot);

        // 6. Verify restored internal state matches exactly
        assertThat(restoredEngine.getTradeSequence()).isEqualTo(engine.getTradeSequence());
        assertThat(restoredEngine.getOrderSequence()).isEqualTo(engine.getOrderSequence());
        assertThat(restoredEngine.getLastTradedPrice()).isEqualTo(engine.getLastTradedPrice());
        assertThat(freshOrderBook.getTotalBidVolume()).isEqualTo(orderBook.getTotalBidVolume());
        assertThat(freshOrderBook.getTotalAskVolume()).isEqualTo(orderBook.getTotalAskVolume());
        assertThat(freshStopBook.getTotalBidVolume()).isEqualTo(stopOrderBook.getTotalBidVolume());
        assertThat(freshStopBook.getTotalAskVolume()).isEqualTo(stopOrderBook.getTotalAskVolume());

        OrderBookDepth depthAfter = freshOrderBook.getDepth(10);
        assertThat(depthAfter.bids()).isEqualTo(depthBefore.bids());
        assertThat(depthAfter.asks()).isEqualTo(depthBefore.asks());

        // 7. Verify UUID-based cancellation works on restored engine
        Order cancelled = restoredEngine.cancelOrder(cancelTargetExternalId);
        assertThat(cancelled).isNotNull();
        assertThat(cancelled.getExternalOrderId()).isEqualTo(cancelTargetExternalId);
        assertThat(cancelled.getStatus()).isEqualTo(OrderStatus.CANCELLED);
        assertThat(freshOrderBook.getTotalBidVolume()).isEqualTo(5_00000000L); // 8 - 3 = 5
    }

    @Test
    @DisplayName(
            "Determinism verified: replaying identical orders from scratch produces identical state")
    void deterministicReplayProducesIdenticalState() {
        OrderBook engine1Book = new OrderBook(SYMBOL);
        StopOrderBook engine1StopBook = new StopOrderBook(SYMBOL);
        MatchingEngine engine1 =
                new MatchingEngine(SYMBOL, engine1Book, engine1StopBook, 0L, 0L, 0L, 500L, 1000);

        OrderBook engine2Book = new OrderBook(SYMBOL);
        StopOrderBook engine2StopBook = new StopOrderBook(SYMBOL);
        MatchingEngine engine2 =
                new MatchingEngine(SYMBOL, engine2Book, engine2StopBook, 0L, 0L, 0L, 500L, 1000);

        UUID userA = UUID.randomUUID();
        UUID userB = UUID.randomUUID();

        List<Order> stream = new ArrayList<>();
        stream.add(
                new Order(
                        1L,
                        UUID.nameUUIDFromBytes("order-1".getBytes(StandardCharsets.UTF_8)),
                        userA,
                        SYMBOL,
                        OrderSide.SELL,
                        OrderType.LIMIT,
                        TimeInForce.GTC,
                        50_000_00000000L,
                        2_00000000L,
                        OrderStatus.NEW,
                        1000L));
        stream.add(
                new Order(
                        2L,
                        UUID.nameUUIDFromBytes("order-2".getBytes(StandardCharsets.UTF_8)),
                        userB,
                        SYMBOL,
                        OrderSide.BUY,
                        OrderType.LIMIT,
                        TimeInForce.GTC,
                        49_000_00000000L,
                        1_00000000L,
                        OrderStatus.NEW,
                        1001L));
        stream.add(
                new Order(
                        3L,
                        UUID.nameUUIDFromBytes("order-3".getBytes(StandardCharsets.UTF_8)),
                        userB,
                        SYMBOL,
                        OrderSide.BUY,
                        50_000_00000000L,
                        1_50000000L,
                        1002L));

        for (Order order : stream) {
            MatchResult res1 = engine1.processOrder(order);
            // Clone order for engine 2
            Order clone =
                    new Order(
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
                            OrderStatus.NEW,
                            order.getTimestamp());
            MatchResult res2 = engine2.processOrder(clone);

            assertThat(res1.trades()).hasSize(res2.trades().size());
            if (!res1.trades().isEmpty()) {
                assertThat(res1.trades().getFirst().tradeId().version()).isEqualTo(7);
                assertThat(res1.trades().getFirst().tradeId().variant()).isEqualTo(2);
                assertThat(res1.trades().getFirst().tradeId())
                        .isEqualTo(res2.trades().getFirst().tradeId());
                assertThat(res1.trades().getFirst().eventId())
                        .isEqualTo(res2.trades().getFirst().eventId());
                assertThat(res1.trades().getFirst().price())
                        .isEqualTo(res2.trades().getFirst().price());
                assertThat(res1.trades().getFirst().quantity())
                        .isEqualTo(res2.trades().getFirst().quantity());
            }
        }

        assertThat(engine1.getTradeSequence()).isEqualTo(engine2.getTradeSequence());
        assertThat(engine1.getLastTradedPrice()).isEqualTo(engine2.getLastTradedPrice());
        assertThat(engine1Book.getTotalAskVolume()).isEqualTo(engine2Book.getTotalAskVolume());
        assertThat(engine1Book.getTotalBidVolume()).isEqualTo(engine2Book.getTotalBidVolume());
        assertThat(engine1.takeSnapshot(10L).snapshotTimestamp()).isEqualTo(1002L);
    }

    @Test
    @DisplayName("snapshot and restore preserve triggered STOP_LIMIT orders resting on OrderBook")
    void snapshotRestorePreservesTriggeredStopLimitRestingOnOrderBook() {
        UUID user1 = UUID.randomUUID();
        UUID user2 = UUID.randomUUID();
        UUID triggeredStopExternalId = UUID.randomUUID();

        // 1. Place conditional STOP_LIMIT buy order (stopPrice=50500, limitPrice=51000, qty=2)
        engine.processOrder(
                createStopLimitOrder(
                        triggeredStopExternalId,
                        user2,
                        OrderSide.BUY,
                        51_000_00000000L,
                        50_500_00000000L,
                        2_00000000L,
                        1000L));

        // 2. Execute a trade at 50500 (qty=1) so LTP reaches 50500 and triggers the stop order;
        //    the triggered stop order has no remaining ask liquidity and rests on the bid book.
        engine.processOrder(
                createLimitOrder(
                        UUID.randomUUID(),
                        user1,
                        OrderSide.SELL,
                        50_500_00000000L,
                        1_00000000L,
                        1001L));
        MatchResult triggerMatch =
                engine.processOrder(
                        createLimitOrder(
                                UUID.randomUUID(),
                                user2,
                                OrderSide.BUY,
                                50_500_00000000L,
                                1_00000000L,
                                1002L));

        assertThat(triggerMatch.triggeredEvents()).hasSize(1);
        assertThat(orderBook.getTotalBidVolume()).isEqualTo(2_00000000L);
        assertThat(stopOrderBook.isEmpty()).isTrue();

        // 3. Snapshot and restore into a fresh engine
        MatchingEngineSnapshot snapshot = engine.takeSnapshot(42L);
        OrderBook freshBook = new OrderBook(SYMBOL);
        StopOrderBook freshStopBook = new StopOrderBook(SYMBOL);
        MatchingEngine restored =
                new MatchingEngine(SYMBOL, freshBook, freshStopBook, 0L, 0L, 0L, 500L, 1000);
        restored.restoreFromSnapshot(snapshot);

        assertThat(freshBook.getTotalBidVolume()).isEqualTo(2_00000000L);
        Order cancelled = restored.cancelOrder(triggeredStopExternalId);
        assertThat(cancelled).isNotNull();
        assertThat(cancelled.getStatus()).isEqualTo(OrderStatus.CANCELLED);
        assertThat(freshBook.getTotalBidVolume()).isZero();
    }

    @Test
    @DisplayName(
            "N+M commands from scratch produces identical book state as N -> snapshot -> restore -> replay M")
    void continuousStreamMatchesSnapshotPlusReplay() {
        UUID userA = UUID.nameUUIDFromBytes("user-a".getBytes(StandardCharsets.UTF_8));
        UUID userB = UUID.nameUUIDFromBytes("user-b".getBytes(StandardCharsets.UTF_8));

        OrderBook fullBook = new OrderBook(SYMBOL);
        StopOrderBook fullStopBook = new StopOrderBook(SYMBOL);
        MatchingEngine fullEngine =
                new MatchingEngine(SYMBOL, fullBook, fullStopBook, 0L, 0L, 0L, 500L, 1000);

        OrderBook partBook = new OrderBook(SYMBOL);
        StopOrderBook partStopBook = new StopOrderBook(SYMBOL);
        MatchingEngine partEngine =
                new MatchingEngine(SYMBOL, partBook, partStopBook, 0L, 0L, 0L, 500L, 1000);

        List<Order> firstN =
                List.of(
                        new Order(
                                fullEngine.nextOrderSequence(),
                                UUID.nameUUIDFromBytes("ord-1".getBytes(StandardCharsets.UTF_8)),
                                userA,
                                SYMBOL,
                                OrderSide.SELL,
                                OrderType.LIMIT,
                                TimeInForce.GTC,
                                52_000_00000000L,
                                2_00000000L,
                                OrderStatus.NEW,
                                1000L),
                        new Order(
                                fullEngine.nextOrderSequence(),
                                UUID.nameUUIDFromBytes("ord-2".getBytes(StandardCharsets.UTF_8)),
                                userB,
                                SYMBOL,
                                OrderSide.BUY,
                                OrderType.LIMIT,
                                TimeInForce.GTC,
                                49_000_00000000L,
                                3_00000000L,
                                OrderStatus.NEW,
                                1001L),
                        Order.stopLimit(
                                fullEngine.nextOrderSequence(),
                                UUID.nameUUIDFromBytes("ord-3".getBytes(StandardCharsets.UTF_8)),
                                userB,
                                SYMBOL,
                                OrderSide.BUY,
                                53_000_00000000L,
                                52_000_00000000L,
                                1_00000000L,
                                1002L));

        for (Order o : firstN) {
            fullEngine.processOrder(o);
            partEngine.nextOrderSequence();
            Order copy =
                    o.isStopLimit()
                            ? Order.stopLimit(
                                    o.getOrderId(),
                                    o.getExternalOrderId(),
                                    o.getUserId(),
                                    o.getSymbol(),
                                    o.getSide(),
                                    o.getPrice(),
                                    o.getStopPrice(),
                                    o.getInitialQuantity(),
                                    o.getTimestamp())
                            : new Order(
                                    o.getOrderId(),
                                    o.getExternalOrderId(),
                                    o.getUserId(),
                                    o.getSymbol(),
                                    o.getSide(),
                                    o.getType(),
                                    o.getTimeInForce(),
                                    o.getPrice(),
                                    o.getInitialQuantity(),
                                    OrderStatus.NEW,
                                    o.getTimestamp());
            partEngine.processOrder(copy);
        }

        MatchingEngineSnapshot snapshot = partEngine.takeSnapshot(2L);
        OrderBook restoredBook = new OrderBook(SYMBOL);
        StopOrderBook restoredStopBook = new StopOrderBook(SYMBOL);
        MatchingEngine restoredEngine =
                new MatchingEngine(SYMBOL, restoredBook, restoredStopBook, 0L, 0L, 0L, 500L, 1000);
        restoredEngine.restoreFromSnapshot(snapshot);

        // Replay M = 2 more orders (crossing trade that triggers the stop order)
        Order m1 =
                new Order(
                        fullEngine.nextOrderSequence(),
                        UUID.nameUUIDFromBytes("ord-4".getBytes(StandardCharsets.UTF_8)),
                        userB,
                        SYMBOL,
                        OrderSide.BUY,
                        OrderType.LIMIT,
                        TimeInForce.GTC,
                        52_000_00000000L,
                        1_00000000L,
                        OrderStatus.NEW,
                        1003L);
        Order m1Replay =
                new Order(
                        restoredEngine.nextOrderSequence(),
                        m1.getExternalOrderId(),
                        m1.getUserId(),
                        m1.getSymbol(),
                        m1.getSide(),
                        m1.getType(),
                        m1.getTimeInForce(),
                        m1.getPrice(),
                        m1.getInitialQuantity(),
                        OrderStatus.NEW,
                        m1.getTimestamp());

        MatchResult fullRes = fullEngine.processOrder(m1);
        MatchResult replayRes = restoredEngine.processOrder(m1Replay);

        assertThat(replayRes.trades()).isEqualTo(fullRes.trades());
        assertThat(replayRes.triggeredEvents()).isEqualTo(fullRes.triggeredEvents());
        assertThat(restoredEngine.getTradeSequence()).isEqualTo(fullEngine.getTradeSequence());
        assertThat(restoredEngine.getOrderSequence()).isEqualTo(fullEngine.getOrderSequence());
        assertThat(restoredEngine.getLastTradedPrice()).isEqualTo(fullEngine.getLastTradedPrice());
        assertThat(restoredBook.getDepth(10)).isEqualTo(fullBook.getDepth(10));
        assertThat(restoredStopBook.totalOrdersCount()).isEqualTo(fullStopBook.totalOrdersCount());
    }
}
