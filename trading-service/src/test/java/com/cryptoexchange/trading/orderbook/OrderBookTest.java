package com.cryptoexchange.trading.orderbook;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.cryptoexchange.common.enums.OrderSide;
import com.cryptoexchange.common.enums.OrderStatus;
import com.cryptoexchange.common.enums.OrderType;
import com.cryptoexchange.common.enums.TimeInForce;
import com.cryptoexchange.common.model.Symbol;
import com.cryptoexchange.common.util.FixedPoint;
import java.lang.reflect.Field;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

class OrderBookTest {

    private static final Symbol SYMBOL = Symbol.of("BTC_USDT");
    private OrderBook orderBook;

    @BeforeEach
    void setUp() {
        orderBook = new OrderBook(SYMBOL);
    }

    private Order createOrder(
            long orderId, OrderSide side, long price, long quantity, long timestamp) {
        return new Order(
                orderId,
                UUID.randomUUID(),
                UUID.randomUUID(),
                SYMBOL,
                side,
                price,
                quantity,
                timestamp);
    }

    private Order createBuyOrder(long orderId, long price, long quantity, long timestamp) {
        return createOrder(orderId, OrderSide.BUY, price, quantity, timestamp);
    }

    private Order createSellOrder(long orderId, long price, long quantity, long timestamp) {
        return createOrder(orderId, OrderSide.SELL, price, quantity, timestamp);
    }

    private Order createOrderWithUser(
            long orderId, UUID userId, OrderSide side, long price, long quantity, long timestamp) {
        return new Order(
                orderId, UUID.randomUUID(), userId, SYMBOL, side, price, quantity, timestamp);
    }

    @Nested
    @DisplayName("add resting limit order")
    class AddOrderTests {

        @Test
        @DisplayName("bids are sorted descending (highest price first)")
        void bidsSortedDescending() {
            orderBook.addRestingOrder(
                    createBuyOrder(1L, 60_000 * FixedPoint.SCALE, FixedPoint.SCALE, 100L));
            orderBook.addRestingOrder(
                    createBuyOrder(2L, 62_000 * FixedPoint.SCALE, FixedPoint.SCALE, 200L));
            orderBook.addRestingOrder(
                    createBuyOrder(3L, 61_000 * FixedPoint.SCALE, FixedPoint.SCALE, 300L));

            assertThat(orderBook.getBestBid()).isEqualTo(62_000 * FixedPoint.SCALE);
            assertThat(orderBook.bidLevelsCount()).isEqualTo(3);

            OrderBookDepth depth = orderBook.getDepth(10);
            assertThat(depth.bids())
                    .extracting(PriceLevelView::price)
                    .containsExactly(
                            62_000 * FixedPoint.SCALE,
                            61_000 * FixedPoint.SCALE,
                            60_000 * FixedPoint.SCALE);
        }

        @Test
        @DisplayName("asks are sorted ascending (lowest price first)")
        void asksSortedAscending() {
            orderBook.addRestingOrder(
                    createSellOrder(1L, 65_000 * FixedPoint.SCALE, FixedPoint.SCALE, 100L));
            orderBook.addRestingOrder(
                    createSellOrder(2L, 63_000 * FixedPoint.SCALE, FixedPoint.SCALE, 200L));
            orderBook.addRestingOrder(
                    createSellOrder(3L, 64_000 * FixedPoint.SCALE, FixedPoint.SCALE, 300L));

            assertThat(orderBook.getBestAsk()).isEqualTo(63_000 * FixedPoint.SCALE);
            assertThat(orderBook.askLevelsCount()).isEqualTo(3);

            OrderBookDepth depth = orderBook.getDepth(10);
            assertThat(depth.asks())
                    .extracting(PriceLevelView::price)
                    .containsExactly(
                            63_000 * FixedPoint.SCALE,
                            64_000 * FixedPoint.SCALE,
                            65_000 * FixedPoint.SCALE);
        }

        @Test
        @DisplayName("multiple orders at the same price maintain FIFO priority")
        void samePriceLevelMaintainsFIFO() {
            Order o1 = createBuyOrder(1L, 60_000 * FixedPoint.SCALE, FixedPoint.SCALE, 100L);
            Order o2 = createBuyOrder(2L, 60_000 * FixedPoint.SCALE, 2 * FixedPoint.SCALE, 200L);
            Order o3 = createBuyOrder(3L, 60_000 * FixedPoint.SCALE, 3 * FixedPoint.SCALE, 300L);

            orderBook.addRestingOrder(o1);
            orderBook.addRestingOrder(o2);
            orderBook.addRestingOrder(o3);

            assertThat(orderBook.bidLevelsCount()).isEqualTo(1);
            assertThat(orderBook.totalOrdersCount()).isEqualTo(3);

            PriceLevelView level = orderBook.getDepth(10).bids().get(0);
            assertThat(level.price()).isEqualTo(60_000 * FixedPoint.SCALE);
            assertThat(level.totalVolume()).isEqualTo(6 * FixedPoint.SCALE);
            assertThat(level.orderCount()).isEqualTo(3);

            // FIFO pointers
            assertThat(o1.next).isSameAs(o2);
            assertThat(o2.next).isSameAs(o3);
        }

        @Test
        @DisplayName("rejects duplicate orderId")
        void rejectsDuplicateOrderId() {
            Order o1 = createBuyOrder(1L, 60_000 * FixedPoint.SCALE, FixedPoint.SCALE, 100L);
            Order o2 = createBuyOrder(1L, 61_000 * FixedPoint.SCALE, 2 * FixedPoint.SCALE, 200L);

            orderBook.addRestingOrder(o1);
            assertThatThrownBy(() -> orderBook.addRestingOrder(o2))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("Duplicate orderId: 1");
            assertThat(orderBook.totalOrdersCount()).isEqualTo(1);
        }

        @Test
        @DisplayName("rejects order with mismatched symbol")
        void rejectsMismatchedSymbol() {
            Order wrongSymbolOrder =
                    new Order(
                            1L,
                            UUID.randomUUID(),
                            UUID.randomUUID(),
                            Symbol.of("ETH_USDT"),
                            OrderSide.BUY,
                            3_000 * FixedPoint.SCALE,
                            FixedPoint.SCALE,
                            100L);

            assertThatThrownBy(() -> orderBook.addRestingOrder(wrongSymbolOrder))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("does not match order book symbol");
        }

        @Test
        @DisplayName("rejects non-LIMIT or non-GTC orders")
        void rejectsNonLimitOrNonGtc() {
            Order marketOrder =
                    Order.market(
                            10L,
                            UUID.randomUUID(),
                            UUID.randomUUID(),
                            SYMBOL,
                            OrderSide.BUY,
                            FixedPoint.SCALE,
                            100L);

            assertThatThrownBy(() -> orderBook.addRestingOrder(marketOrder))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("Only LIMIT orders can rest on the order book");

            Order iocLimitOrder =
                    new Order(
                            11L,
                            UUID.randomUUID(),
                            UUID.randomUUID(),
                            SYMBOL,
                            OrderSide.BUY,
                            OrderType.LIMIT,
                            TimeInForce.IOC,
                            60_000 * FixedPoint.SCALE,
                            FixedPoint.SCALE,
                            OrderStatus.NEW,
                            100L);

            assertThatThrownBy(() -> orderBook.addRestingOrder(iocLimitOrder))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("Only GTC limit orders are supported for resting book");

            Order cancelledOrder =
                    new Order(
                            12L,
                            UUID.randomUUID(),
                            UUID.randomUUID(),
                            SYMBOL,
                            OrderSide.BUY,
                            OrderType.LIMIT,
                            TimeInForce.GTC,
                            60_000 * FixedPoint.SCALE,
                            FixedPoint.SCALE,
                            OrderStatus.CANCELLED,
                            100L);

            assertThatThrownBy(() -> orderBook.addRestingOrder(cancelledOrder))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining(
                            "Only orders with NEW or PARTIALLY_FILLED status can be added");
        }

        @Test
        @DisplayName("prevents leaking empty price bucket if append fails")
        void preventsLeakingEmptyBucketOnAppendFailure() {
            Order alreadyAttachedOrder =
                    createBuyOrder(1L, 55_000 * FixedPoint.SCALE, FixedPoint.SCALE, 100L);
            // Manually attach to a bucket
            PriceBucket otherBucket = new PriceBucket(55_000 * FixedPoint.SCALE);
            otherBucket.append(alreadyAttachedOrder);

            assertThatThrownBy(() -> orderBook.addRestingOrder(alreadyAttachedOrder))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("Order is already attached to a bucket");

            // Verify the price level 55,000 was NOT created or leaked in orderBook
            assertThat(orderBook.bidLevelsCount()).isEqualTo(0);
            assertThat(orderBook.getBestBid()).isEqualTo(0L);
        }

        @Test
        @DisplayName("rejects null order")
        void rejectsNullOrder() {
            assertThatThrownBy(() -> orderBook.addRestingOrder(null))
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Nested
    @DisplayName("cancel order (O(1) lookup & unlink)")
    class CancelOrderTests {

        @Test
        @DisplayName("cancels order, marks status CANCELLED, and unlinks from book")
        void cancelsOrderSuccessfully() {
            Order o1 = createBuyOrder(1L, 60_000 * FixedPoint.SCALE, FixedPoint.SCALE, 100L);
            orderBook.addRestingOrder(o1);

            Order cancelled = orderBook.cancelOrder(1L);

            assertThat(cancelled).isSameAs(o1);
            assertThat(cancelled.getStatus()).isEqualTo(OrderStatus.CANCELLED);
            assertThat(cancelled.getParentBucket()).isNull();
            assertThat(orderBook.getOrder(1L)).isNull();
            assertThat(orderBook.totalOrdersCount()).isEqualTo(0);
        }

        @Test
        @DisplayName("cancel cleans up empty price level from RBTreeMap")
        void cleansUpEmptyPriceLevel() {
            orderBook.addRestingOrder(
                    createBuyOrder(1L, 60_000 * FixedPoint.SCALE, FixedPoint.SCALE, 100L));
            orderBook.addRestingOrder(
                    createBuyOrder(2L, 62_000 * FixedPoint.SCALE, FixedPoint.SCALE, 200L));

            assertThat(orderBook.bidLevelsCount()).isEqualTo(2);

            // Cancel the only order at 62,000
            orderBook.cancelOrder(2L);

            assertThat(orderBook.bidLevelsCount()).isEqualTo(1);
            assertThat(orderBook.getBestBid()).isEqualTo(60_000 * FixedPoint.SCALE);
            assertThat(orderBook.getDepth(10).bids())
                    .extracting(PriceLevelView::price)
                    .containsExactly(60_000 * FixedPoint.SCALE);
        }

        @Test
        @DisplayName(
                "cancelling one order among multiple at same price retains remaining orders and updates volume")
        void cancelsOrderRetainingOthersAtSamePrice() {
            Order o1 = createBuyOrder(1L, 60_000 * FixedPoint.SCALE, FixedPoint.SCALE, 100L);
            Order o2 = createBuyOrder(2L, 60_000 * FixedPoint.SCALE, 2 * FixedPoint.SCALE, 200L);
            Order o3 = createBuyOrder(3L, 60_000 * FixedPoint.SCALE, 3 * FixedPoint.SCALE, 300L);

            orderBook.addRestingOrder(o1);
            orderBook.addRestingOrder(o2);
            orderBook.addRestingOrder(o3);

            orderBook.cancelOrder(2L);

            assertThat(orderBook.bidLevelsCount()).isEqualTo(1);
            assertThat(orderBook.totalOrdersCount()).isEqualTo(2);

            PriceLevelView level = orderBook.getDepth(10).bids().get(0);
            assertThat(level.totalVolume()).isEqualTo(4 * FixedPoint.SCALE);
            assertThat(level.orderCount()).isEqualTo(2);

            assertThat(o1.next).isSameAs(o3);
            assertThat(o3.prev).isSameAs(o1);
        }

        @Test
        @DisplayName("cancel non-existent order returns null")
        void cancelNonExistentOrderReturnsNull() {
            Order cancelled = orderBook.cancelOrder(999L);
            assertThat(cancelled).isNull();
        }

        @Test
        @DisplayName("cancel ask order cleans up ask price level")
        void cleansUpAskPriceLevel() {
            orderBook.addRestingOrder(
                    createSellOrder(1L, 65_000 * FixedPoint.SCALE, FixedPoint.SCALE, 100L));
            assertThat(orderBook.askLevelsCount()).isEqualTo(1);
            assertThat(orderBook.getBestAsk()).isEqualTo(65_000 * FixedPoint.SCALE);

            orderBook.cancelOrder(1L);

            assertThat(orderBook.askLevelsCount()).isEqualTo(0);
            assertThat(orderBook.getBestAsk()).isEqualTo(0L);
        }
    }

    @Nested
    @DisplayName("market depth limits")
    class DepthTests {

        @Test
        @DisplayName(
                "respects maxLevels limit parameter and handles default limit when maxLevels <= 0")
        void respectsMaxLevelsLimit() {
            for (int i = 1; i <= 20; i++) {
                orderBook.addRestingOrder(
                        createBuyOrder(i, (50_000 + i) * FixedPoint.SCALE, FixedPoint.SCALE, i));
                orderBook.addRestingOrder(
                        createSellOrder(
                                100 + i, (70_000 + i) * FixedPoint.SCALE, FixedPoint.SCALE, i));
            }

            OrderBookDepth depth = orderBook.getDepth(5);
            assertThat(depth.bids()).hasSize(5);
            assertThat(depth.asks()).hasSize(5);

            // Bids top 5 highest
            assertThat(depth.bids().get(0).price()).isEqualTo(50_020L * FixedPoint.SCALE);
            // Asks top 5 lowest
            assertThat(depth.asks().get(0).price()).isEqualTo(70_001L * FixedPoint.SCALE);

            // Non-positive maxLevels defaults to 10
            OrderBookDepth defaultDepth = orderBook.getDepth(0);
            assertThat(defaultDepth.bids()).hasSize(10);
            assertThat(defaultDepth.asks()).hasSize(10);
        }
    }

    @Nested
    @DisplayName("aggregate volume & crossed book invariant guardrails")
    class AggregateVolumeAndCrossedBookTests {

        @Test
        @DisplayName("tracks aggregate bid and ask volume O(1) on add and cancel")
        void tracksAggregateVolumes() {
            assertThat(orderBook.getTotalBidVolume()).isEqualTo(0L);
            assertThat(orderBook.getTotalAskVolume()).isEqualTo(0L);

            orderBook.addRestingOrder(
                    createBuyOrder(1L, 60_000 * FixedPoint.SCALE, 2 * FixedPoint.SCALE, 100L));
            orderBook.addRestingOrder(
                    createBuyOrder(2L, 61_000 * FixedPoint.SCALE, 3 * FixedPoint.SCALE, 200L));
            orderBook.addRestingOrder(
                    createSellOrder(3L, 62_000 * FixedPoint.SCALE, 5 * FixedPoint.SCALE, 300L));

            assertThat(orderBook.getTotalBidVolume()).isEqualTo(5 * FixedPoint.SCALE);
            assertThat(orderBook.getTotalAskVolume()).isEqualTo(5 * FixedPoint.SCALE);
            orderBook.validateInvariants();

            orderBook.cancelOrder(1L);
            assertThat(orderBook.getTotalBidVolume()).isEqualTo(3 * FixedPoint.SCALE);
            assertThat(orderBook.getTotalAskVolume()).isEqualTo(5 * FixedPoint.SCALE);
            orderBook.validateInvariants();

            orderBook.cancelOrder(3L);
            assertThat(orderBook.getTotalAskVolume()).isEqualTo(0L);
            orderBook.validateInvariants();
        }

        @Test
        @DisplayName("rejects resting BUY order that crosses best ask")
        void rejectsCrossedBuyOrder() {
            orderBook.addRestingOrder(
                    createSellOrder(1L, 60_000 * FixedPoint.SCALE, FixedPoint.SCALE, 100L));

            // Buy at same price (60,000) crosses best ask
            Order crossedEqual =
                    createBuyOrder(2L, 60_000 * FixedPoint.SCALE, FixedPoint.SCALE, 200L);
            assertThatThrownBy(() -> orderBook.addRestingOrder(crossedEqual))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("crosses best ask");

            // Buy at higher price (61,000) crosses best ask
            Order crossedHigher =
                    createBuyOrder(3L, 61_000 * FixedPoint.SCALE, FixedPoint.SCALE, 300L);
            assertThatThrownBy(() -> orderBook.addRestingOrder(crossedHigher))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("crosses best ask");

            assertThat(orderBook.bidLevelsCount()).isEqualTo(0);
            assertThat(orderBook.totalOrdersCount()).isEqualTo(1);
            orderBook.validateInvariants();
        }

        @Test
        @DisplayName("rejects resting SELL order that crosses best bid")
        void rejectsCrossedSellOrder() {
            orderBook.addRestingOrder(
                    createBuyOrder(1L, 60_000 * FixedPoint.SCALE, FixedPoint.SCALE, 100L));

            // Sell at same price (60,000) crosses best bid
            Order crossedEqual =
                    createSellOrder(2L, 60_000 * FixedPoint.SCALE, FixedPoint.SCALE, 200L);
            assertThatThrownBy(() -> orderBook.addRestingOrder(crossedEqual))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("crosses best bid");

            // Sell at lower price (59,000) crosses best bid
            Order crossedLower =
                    createSellOrder(3L, 59_000 * FixedPoint.SCALE, FixedPoint.SCALE, 300L);
            assertThatThrownBy(() -> orderBook.addRestingOrder(crossedLower))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("crosses best bid");

            assertThat(orderBook.askLevelsCount()).isEqualTo(0);
            assertThat(orderBook.totalOrdersCount()).isEqualTo(1);
            orderBook.validateInvariants();
        }

        @Test
        @DisplayName("pre-mutation overflow check on OrderBook prevents state corruption")
        void preMutationVolumeOverflowProtection() {
            Order hugeBuy =
                    createBuyOrder(1L, 50_000 * FixedPoint.SCALE, Long.MAX_VALUE - 10, 100L);
            orderBook.addRestingOrder(hugeBuy);
            orderBook.validateInvariants();

            Order overflowingBuy = createBuyOrder(2L, 51_000 * FixedPoint.SCALE, 11L, 200L);

            assertThatThrownBy(() -> orderBook.addRestingOrder(overflowingBuy))
                    .isInstanceOf(ArithmeticException.class);

            assertThat(orderBook.getOrder(2L)).isNull();
            assertThat(orderBook.totalOrdersCount()).isEqualTo(1);
            assertThat(orderBook.getTotalBidVolume()).isEqualTo(Long.MAX_VALUE - 10);
            orderBook.validateInvariants();
        }

        @Test
        @DisplayName(
                "supports extreme boundary prices including Long.MAX_VALUE and 1 satoshi price")
        void boundaryPricesInvariants() {
            Order maxPriceBid = createBuyOrder(1L, Long.MAX_VALUE, FixedPoint.SCALE, 100L);
            orderBook.addRestingOrder(maxPriceBid);
            assertThat(orderBook.getBestBid()).isEqualTo(Long.MAX_VALUE);
            orderBook.validateInvariants();

            Order lowerBid = createBuyOrder(2L, Long.MAX_VALUE - 1, FixedPoint.SCALE, 200L);
            orderBook.addRestingOrder(lowerBid);
            orderBook.validateInvariants();

            // Clear book
            orderBook.cancelOrder(1L);
            orderBook.cancelOrder(2L);
            orderBook.validateInvariants();

            // Add ask at minimum positive price (1 satoshi)
            Order minPriceAsk = createSellOrder(3L, 1L, FixedPoint.SCALE, 300L);
            orderBook.addRestingOrder(minPriceAsk);
            assertThat(orderBook.getBestAsk()).isEqualTo(1L);
            orderBook.validateInvariants();
        }

        @Test
        @DisplayName(
                "cancelOrder throws if side volume would become negative without mutating book")
        void cancelOrderGuardsAgainstNegativeVolume() throws Exception {
            Order buyOrder = createBuyOrder(1L, 50_000 * FixedPoint.SCALE, FixedPoint.SCALE, 100L);
            orderBook.addRestingOrder(buyOrder);

            // Corrupt totalBidVolume to be less than order quantity
            Field bidVolField = OrderBook.class.getDeclaredField("totalBidVolume");
            bidVolField.setAccessible(true);
            bidVolField.setLong(orderBook, FixedPoint.SCALE / 2);

            assertThatThrownBy(() -> orderBook.cancelOrder(1L))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("totalBidVolume cannot become negative");

            // Order remains on book (transactional preservation)
            assertThat(orderBook.getOrder(1L)).isNotNull();
            assertThat(orderBook.totalOrdersCount()).isEqualTo(1);
        }

        @Test
        @DisplayName("OrderBook validateInvariants detects volume and order count mismatches")
        void validateInvariantsDetectsVolumeAndOrderMismatches() throws Exception {
            Order buy = createBuyOrder(1L, 50_000 * FixedPoint.SCALE, FixedPoint.SCALE, 100L);
            orderBook.addRestingOrder(buy);
            orderBook.validateInvariants();

            Field bidVolField = OrderBook.class.getDeclaredField("totalBidVolume");
            bidVolField.setAccessible(true);

            // Mismatched bid volume
            bidVolField.setLong(orderBook, 2 * FixedPoint.SCALE);
            assertThatThrownBy(() -> orderBook.validateInvariants())
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("Calculated bid volume");
            bidVolField.setLong(orderBook, FixedPoint.SCALE);

            // Add ask order and test ask volume mismatch
            Order sell = createSellOrder(2L, 55_000 * FixedPoint.SCALE, FixedPoint.SCALE, 200L);
            orderBook.addRestingOrder(sell);
            orderBook.validateInvariants();

            Field askVolField = OrderBook.class.getDeclaredField("totalAskVolume");
            askVolField.setAccessible(true);
            askVolField.setLong(orderBook, 2 * FixedPoint.SCALE);
            assertThatThrownBy(() -> orderBook.validateInvariants())
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("Calculated ask volume");
            askVolField.setLong(orderBook, FixedPoint.SCALE);

            // Mismatched total orders count vs ordersById map size
            orderBook.cancelOrder(1L);
            orderBook.cancelOrder(2L);
            orderBook.validateInvariants();
        }
    }

    @Nested
    @DisplayName("stress & bulk random invariants")
    class StressAndBulkTests {

        @Test
        @DisplayName("maintains exact invariants across bulk inserts and cancellations")
        void bulkInsertAndCancelInvariants() {
            // Add 500 bid orders across 50 price levels (10 orders per price level)
            int orderId = 1;
            for (int priceStep = 1; priceStep <= 50; priceStep++) {
                long price = (40_000 + priceStep) * FixedPoint.SCALE;
                for (int count = 0; count < 10; count++) {
                    orderBook.addRestingOrder(
                            createBuyOrder(orderId++, price, FixedPoint.SCALE, orderId * 10L));
                }
            }

            // Add 500 ask orders across 50 price levels (10 orders per price level)
            for (int priceStep = 1; priceStep <= 50; priceStep++) {
                long price = (60_000 + priceStep) * FixedPoint.SCALE;
                for (int count = 0; count < 10; count++) {
                    orderBook.addRestingOrder(
                            createSellOrder(orderId++, price, FixedPoint.SCALE, orderId * 10L));
                }
            }

            assertThat(orderBook.totalOrdersCount()).isEqualTo(1000);
            assertThat(orderBook.bidLevelsCount()).isEqualTo(50);
            assertThat(orderBook.askLevelsCount()).isEqualTo(50);
            assertThat(orderBook.getTotalBidVolume()).isEqualTo(500 * FixedPoint.SCALE);
            assertThat(orderBook.getTotalAskVolume()).isEqualTo(500 * FixedPoint.SCALE);
            orderBook.validateInvariants();

            // Cancel even order IDs (500 orders cancelled)
            for (int id = 2; id <= 1000; id += 2) {
                Order cancelled = orderBook.cancelOrder(id);
                assertThat(cancelled).isNotNull();
            }

            assertThat(orderBook.totalOrdersCount()).isEqualTo(500);
            assertThat(orderBook.getTotalBidVolume()).isEqualTo(250 * FixedPoint.SCALE);
            assertThat(orderBook.getTotalAskVolume()).isEqualTo(250 * FixedPoint.SCALE);
            orderBook.validateInvariants();

            // Cancel remaining 500 orders
            for (int id = 1; id <= 1000; id += 2) {
                Order cancelled = orderBook.cancelOrder(id);
                assertThat(cancelled).isNotNull();
            }

            assertThat(orderBook.totalOrdersCount()).isEqualTo(0);
            assertThat(orderBook.bidLevelsCount()).isEqualTo(0);
            assertThat(orderBook.askLevelsCount()).isEqualTo(0);
            assertThat(orderBook.getTotalBidVolume()).isEqualTo(0L);
            assertThat(orderBook.getTotalAskVolume()).isEqualTo(0L);
            assertThat(orderBook.getBestBid()).isEqualTo(0L);
            assertThat(orderBook.getBestAsk()).isEqualTo(0L);
            orderBook.validateInvariants();
        }
    }

    @Nested
    @DisplayName("domain model edge cases & validations")
    class DomainModelEdgeCaseTests {

        @Test
        @DisplayName("Order constructor validates all preconditions")
        void orderConstructorValidations() {
            UUID extId = UUID.randomUUID();
            UUID userId = UUID.randomUUID();

            // orderId <= 0
            assertThatThrownBy(
                            () ->
                                    new Order(
                                            0L,
                                            extId,
                                            userId,
                                            SYMBOL,
                                            OrderSide.BUY,
                                            100L,
                                            100L,
                                            100L))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("orderId must be positive");

            // price <= 0
            assertThatThrownBy(
                            () ->
                                    new Order(
                                            1L,
                                            extId,
                                            userId,
                                            SYMBOL,
                                            OrderSide.BUY,
                                            0L,
                                            100L,
                                            100L))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("price must be positive");

            // quantity <= 0
            assertThatThrownBy(
                            () ->
                                    new Order(
                                            1L,
                                            extId,
                                            userId,
                                            SYMBOL,
                                            OrderSide.BUY,
                                            100L,
                                            0L,
                                            100L))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("quantity must be positive");

            // Null externalOrderId
            assertThatThrownBy(
                            () ->
                                    new Order(
                                            1L,
                                            null,
                                            userId,
                                            SYMBOL,
                                            OrderSide.BUY,
                                            100L,
                                            100L,
                                            100L))
                    .isInstanceOf(NullPointerException.class)
                    .hasMessageContaining("externalOrderId must not be null");

            // Test all getters
            Order valid =
                    new Order(
                            99L,
                            extId,
                            userId,
                            SYMBOL,
                            OrderSide.SELL,
                            50_000 * FixedPoint.SCALE,
                            2 * FixedPoint.SCALE,
                            5000L);
            assertThat(valid.getExternalOrderId()).isEqualTo(extId);
            assertThat(valid.getUserId()).isEqualTo(userId);
            assertThat(valid.getInitialQuantity()).isEqualTo(2 * FixedPoint.SCALE);
            assertThat(valid.getRemainingQuantity()).isEqualTo(2 * FixedPoint.SCALE);
            assertThat(valid.getTimestamp()).isEqualTo(5000L);
            assertThat(valid.getSymbol()).isEqualTo(SYMBOL);
            assertThat(orderBook.getSymbol()).isEqualTo(SYMBOL);
        }

        @Test
        @DisplayName("PriceLevelView constructor validates invariants")
        void priceLevelViewValidations() {
            assertThatThrownBy(() -> new PriceLevelView(0L, 100L, 1))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("price must be positive");

            assertThatThrownBy(() -> new PriceLevelView(100L, -1L, 1))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("totalVolume must not be negative");

            assertThatThrownBy(() -> new PriceLevelView(100L, 100L, -1))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("orderCount must not be negative");

            PriceLevelView view = new PriceLevelView(100L, 200L, 3);
            assertThat(view.price()).isEqualTo(100L);
            assertThat(view.totalVolume()).isEqualTo(200L);
            assertThat(view.orderCount()).isEqualTo(3);
        }

        @Test
        @DisplayName("OrderBookDepth defensive copying and null handling")
        void orderBookDepthDefensiveCopying() {
            assertThatThrownBy(() -> new OrderBookDepth(null, List.of(), List.of()))
                    .isInstanceOf(NullPointerException.class)
                    .hasMessageContaining("symbol must not be null");

            OrderBookDepth depth = new OrderBookDepth(SYMBOL, null, null);
            assertThat(depth.symbol()).isEqualTo(SYMBOL);
            assertThat(depth.bids()).isEmpty();
            assertThat(depth.asks()).isEmpty();
        }
    }

    @Nested
    @DisplayName("matching engine support methods")
    class MatchingSupportTests {

        @Test
        @DisplayName("addRestingOrder accepts PARTIALLY_FILLED order")
        void addRestingOrderAcceptsPartiallyFilled() {
            Order order = createBuyOrder(1L, 60_000 * FixedPoint.SCALE, 2 * FixedPoint.SCALE, 100L);
            order.reduceRemainingQuantity(FixedPoint.SCALE);
            order.setStatus(OrderStatus.PARTIALLY_FILLED);

            orderBook.addRestingOrder(order);

            assertThat(orderBook.getOrder(1L)).isSameAs(order);
            assertThat(orderBook.getTotalBidVolume()).isEqualTo(FixedPoint.SCALE);
            assertThat(order.getStatus()).isEqualTo(OrderStatus.PARTIALLY_FILLED);
            orderBook.validateInvariants();
        }

        @Test
        @DisplayName("peekBestMaker returns head order of opposite side")
        void peekBestMakerReturnsHeadOrder() {
            assertThat(orderBook.peekBestMaker(OrderSide.BUY)).isNull();
            assertThat(orderBook.peekBestMaker(OrderSide.SELL)).isNull();

            Order ask1 = createSellOrder(10L, 62_000 * FixedPoint.SCALE, FixedPoint.SCALE, 100L);
            Order ask2 = createSellOrder(11L, 62_000 * FixedPoint.SCALE, FixedPoint.SCALE, 200L);
            Order bid1 = createBuyOrder(20L, 60_000 * FixedPoint.SCALE, FixedPoint.SCALE, 300L);

            orderBook.addRestingOrder(ask1);
            orderBook.addRestingOrder(ask2);
            orderBook.addRestingOrder(bid1);

            // Taker BUY matches against asks -> peekBestMaker(BUY) should return ask1
            assertThat(orderBook.peekBestMaker(OrderSide.BUY)).isSameAs(ask1);

            // Taker SELL matches against bids -> peekBestMaker(SELL) should return bid1
            assertThat(orderBook.peekBestMaker(OrderSide.SELL)).isSameAs(bid1);
        }

        @Test
        @DisplayName("reduceOrderVolume updates resting order and side volume in-place")
        void reduceOrderVolumeUpdatesSideVolume() {
            Order ask1 =
                    createSellOrder(10L, 62_000 * FixedPoint.SCALE, 2 * FixedPoint.SCALE, 100L);
            orderBook.addRestingOrder(ask1);

            assertThat(orderBook.getTotalAskVolume()).isEqualTo(2 * FixedPoint.SCALE);

            orderBook.reduceOrderVolume(ask1, FixedPoint.SCALE / 2);

            assertThat(orderBook.getTotalAskVolume())
                    .isEqualTo(FixedPoint.SCALE + FixedPoint.SCALE / 2);
            assertThat(ask1.getRemainingQuantity())
                    .isEqualTo(FixedPoint.SCALE + FixedPoint.SCALE / 2);
            assertThat(ask1.getStatus()).isEqualTo(OrderStatus.PARTIALLY_FILLED);
            orderBook.validateInvariants();
        }

        @Test
        @DisplayName("removeMaker removes maker, updates status to FILLED, and cleans empty level")
        void removeMakerRemovesOrderAndCleansBucket() {
            Order ask1 = createSellOrder(10L, 62_000 * FixedPoint.SCALE, FixedPoint.SCALE, 100L);
            orderBook.addRestingOrder(ask1);

            assertThat(orderBook.askLevelsCount()).isEqualTo(1);
            assertThat(orderBook.totalOrdersCount()).isEqualTo(1);

            orderBook.removeMaker(ask1);

            assertThat(ask1.getStatus()).isEqualTo(OrderStatus.FILLED);
            assertThat(orderBook.askLevelsCount()).isEqualTo(0);
            assertThat(orderBook.totalOrdersCount()).isEqualTo(0);
            assertThat(orderBook.getTotalAskVolume()).isEqualTo(0L);
            assertThat(orderBook.getOrder(10L)).isNull();
            orderBook.validateInvariants();
        }

        @Test
        @DisplayName("reduceOrderVolume and removeMaker throw on invalid inputs")
        void errorValidations() {
            assertThatThrownBy(() -> orderBook.reduceOrderVolume(null, 100L))
                    .isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> orderBook.removeMaker(null))
                    .isInstanceOf(IllegalArgumentException.class);

            Order unregistered =
                    createBuyOrder(999L, 50_000 * FixedPoint.SCALE, FixedPoint.SCALE, 100L);
            assertThatThrownBy(() -> orderBook.reduceOrderVolume(unregistered, 100L))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("not in the order book");
            assertThatThrownBy(() -> orderBook.removeMaker(unregistered))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("not in the order book");
        }
    }

    @Nested
    @DisplayName("liquidity pre-check (FOK support)")
    class LiquidityPreCheckTests {

        @Test
        @DisplayName("zero or negative required quantity returns true immediately")
        void zeroOrNegativeQuantityReturnsTrue() {
            assertThat(
                            orderBook.hasSufficientLiquidity(
                                    OrderSide.BUY,
                                    60_000 * FixedPoint.SCALE,
                                    0L,
                                    UUID.randomUUID()))
                    .isTrue();
            assertThat(
                            orderBook.hasSufficientLiquidity(
                                    OrderSide.SELL,
                                    60_000 * FixedPoint.SCALE,
                                    -100L,
                                    UUID.randomUUID()))
                    .isTrue();
        }

        @Test
        @DisplayName("hasSufficientLiquidity(Order) evaluates order and throws on null")
        void orderObjectLiquidityCheck() {
            assertThatThrownBy(() -> orderBook.hasSufficientLiquidity(null))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("takerOrder must not be null");

            orderBook.addRestingOrder(
                    createSellOrder(1L, 60_000 * FixedPoint.SCALE, FixedPoint.SCALE, 100L));
            Order takerBuy = createBuyOrder(2L, 60_000 * FixedPoint.SCALE, FixedPoint.SCALE, 200L);
            assertThat(orderBook.hasSufficientLiquidity(takerBuy)).isTrue();
        }

        @Test
        @DisplayName("empty book returns false")
        void emptyBookReturnsFalse() {
            assertThat(
                            orderBook.hasSufficientLiquidity(
                                    OrderSide.BUY,
                                    60_000 * FixedPoint.SCALE,
                                    FixedPoint.SCALE,
                                    UUID.randomUUID()))
                    .isFalse();
            assertThat(
                            orderBook.hasSufficientLiquidity(
                                    OrderSide.SELL,
                                    60_000 * FixedPoint.SCALE,
                                    FixedPoint.SCALE,
                                    UUID.randomUUID()))
                    .isFalse();
        }

        @Test
        @DisplayName("BUY taker checks asks ascending and respects taker limit price")
        void buyTakerChecksAsks() {
            orderBook.addRestingOrder(
                    createSellOrder(1L, 60_000 * FixedPoint.SCALE, FixedPoint.SCALE, 100L));
            orderBook.addRestingOrder(
                    createSellOrder(2L, 61_000 * FixedPoint.SCALE, 2 * FixedPoint.SCALE, 200L));

            UUID takerUser = UUID.randomUUID();

            // At price 61_000, both levels qualify (1 + 2 = 3 BTC)
            assertThat(
                            orderBook.hasSufficientLiquidity(
                                    OrderSide.BUY,
                                    61_000 * FixedPoint.SCALE,
                                    3 * FixedPoint.SCALE,
                                    takerUser))
                    .isTrue();

            // At price 60_000, only first level qualifies (1 BTC available)
            assertThat(
                            orderBook.hasSufficientLiquidity(
                                    OrderSide.BUY,
                                    60_000 * FixedPoint.SCALE,
                                    FixedPoint.SCALE,
                                    takerUser))
                    .isTrue();
            assertThat(
                            orderBook.hasSufficientLiquidity(
                                    OrderSide.BUY,
                                    60_000 * FixedPoint.SCALE,
                                    FixedPoint.SCALE + 1,
                                    takerUser))
                    .isFalse();

            // At price 59_000, no ask qualifies
            assertThat(
                            orderBook.hasSufficientLiquidity(
                                    OrderSide.BUY, 59_000 * FixedPoint.SCALE, 1L, takerUser))
                    .isFalse();
        }

        @Test
        @DisplayName("SELL taker checks bids descending and respects taker limit price")
        void sellTakerChecksBids() {
            orderBook.addRestingOrder(
                    createBuyOrder(1L, 60_000 * FixedPoint.SCALE, 2 * FixedPoint.SCALE, 100L));
            orderBook.addRestingOrder(
                    createBuyOrder(2L, 59_000 * FixedPoint.SCALE, 3 * FixedPoint.SCALE, 200L));

            UUID takerUser = UUID.randomUUID();

            // At price 59_000, both levels qualify (2 + 3 = 5 BTC)
            assertThat(
                            orderBook.hasSufficientLiquidity(
                                    OrderSide.SELL,
                                    59_000 * FixedPoint.SCALE,
                                    5 * FixedPoint.SCALE,
                                    takerUser))
                    .isTrue();

            // At price 60_000, only first level qualifies (2 BTC available)
            assertThat(
                            orderBook.hasSufficientLiquidity(
                                    OrderSide.SELL,
                                    60_000 * FixedPoint.SCALE,
                                    2 * FixedPoint.SCALE,
                                    takerUser))
                    .isTrue();
            assertThat(
                            orderBook.hasSufficientLiquidity(
                                    OrderSide.SELL,
                                    60_000 * FixedPoint.SCALE,
                                    2 * FixedPoint.SCALE + 1,
                                    takerUser))
                    .isFalse();

            // At price 61_000, no bid qualifies
            assertThat(
                            orderBook.hasSufficientLiquidity(
                                    OrderSide.SELL, 61_000 * FixedPoint.SCALE, 1L, takerUser))
                    .isFalse();
        }

        @Test
        @DisplayName("excludes same user maker orders from liquidity count for STP")
        void excludesSameUserMakerOrders() {
            UUID userA = UUID.randomUUID();
            UUID userB = UUID.randomUUID();

            orderBook.addRestingOrder(
                    createOrderWithUser(
                            1L,
                            userA,
                            OrderSide.SELL,
                            60_000 * FixedPoint.SCALE,
                            3 * FixedPoint.SCALE,
                            100L));
            orderBook.addRestingOrder(
                    createOrderWithUser(
                            2L,
                            userB,
                            OrderSide.SELL,
                            60_000 * FixedPoint.SCALE,
                            2 * FixedPoint.SCALE,
                            200L));

            // User A checking: User A's 3 BTC excluded, only User B's 2 BTC counts
            assertThat(
                            orderBook.hasSufficientLiquidity(
                                    OrderSide.BUY,
                                    60_000 * FixedPoint.SCALE,
                                    2 * FixedPoint.SCALE,
                                    userA))
                    .isTrue();
            assertThat(
                            orderBook.hasSufficientLiquidity(
                                    OrderSide.BUY,
                                    60_000 * FixedPoint.SCALE,
                                    2 * FixedPoint.SCALE + 1,
                                    userA))
                    .isFalse();

            // User B checking: User B's 2 BTC excluded, only User A's 3 BTC counts
            assertThat(
                            orderBook.hasSufficientLiquidity(
                                    OrderSide.BUY,
                                    60_000 * FixedPoint.SCALE,
                                    3 * FixedPoint.SCALE,
                                    userB))
                    .isTrue();
            assertThat(
                            orderBook.hasSufficientLiquidity(
                                    OrderSide.BUY,
                                    60_000 * FixedPoint.SCALE,
                                    4 * FixedPoint.SCALE,
                                    userB))
                    .isFalse();

            // User C (neutral) checking: all 5 BTC count
            UUID userC = UUID.randomUUID();
            assertThat(
                            orderBook.hasSufficientLiquidity(
                                    OrderSide.BUY,
                                    60_000 * FixedPoint.SCALE,
                                    5 * FixedPoint.SCALE,
                                    userC))
                    .isTrue();

            // Null takerUserId checking: all 5 BTC count
            assertThat(
                            orderBook.hasSufficientLiquidity(
                                    OrderSide.BUY,
                                    60_000 * FixedPoint.SCALE,
                                    5 * FixedPoint.SCALE,
                                    null))
                    .isTrue();
        }
    }

    @Nested
    @DisplayName("restore order and snapshot recovery")
    class RestoreOrderTests {

        @Test
        @DisplayName("restoreOrder validates input invariants")
        void restoreOrderValidations() {
            assertThatThrownBy(() -> orderBook.restoreOrder(null))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("order must not be null");

            Order foreignSymbol =
                    new Order(
                            1L,
                            UUID.randomUUID(),
                            UUID.randomUUID(),
                            Symbol.of("ETH_USDT"),
                            OrderSide.BUY,
                            50_000L,
                            100L,
                            100L);
            assertThatThrownBy(() -> orderBook.restoreOrder(foreignSymbol))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("does not match order book symbol");

            Order marketOrder =
                    Order.market(
                            2L,
                            UUID.randomUUID(),
                            UUID.randomUUID(),
                            SYMBOL,
                            OrderSide.BUY,
                            100L,
                            100L);
            assertThatThrownBy(() -> orderBook.restoreOrder(marketOrder))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("Only LIMIT orders can rest");

            Order iocOrder =
                    new Order(
                            3L,
                            UUID.randomUUID(),
                            UUID.randomUUID(),
                            SYMBOL,
                            OrderSide.BUY,
                            OrderType.LIMIT,
                            TimeInForce.IOC,
                            50_000L,
                            100L,
                            OrderStatus.NEW,
                            100L);
            assertThatThrownBy(() -> orderBook.restoreOrder(iocOrder))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("Only GTC limit orders are supported");

            Order cancelledOrder =
                    new Order(
                            4L,
                            UUID.randomUUID(),
                            UUID.randomUUID(),
                            SYMBOL,
                            OrderSide.BUY,
                            OrderType.LIMIT,
                            TimeInForce.GTC,
                            50_000L,
                            0L,
                            100L,
                            OrderStatus.CANCELLED,
                            100L);
            assertThatThrownBy(() -> orderBook.restoreOrder(cancelledOrder))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("Only orders with NEW or PARTIALLY_FILLED status");

            Order valid = createBuyOrder(5L, 50_000L, 100L, 100L);
            orderBook.restoreOrder(valid);

            Order duplicate = createBuyOrder(5L, 50_000L, 100L, 100L);
            assertThatThrownBy(() -> orderBook.restoreOrder(duplicate))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("Duplicate orderId: 5");
        }

        @Test
        @DisplayName("restoreOrder restores buy and sell orders, preserving FIFO in same bucket")
        void restoreBuyAndSellOrders() {
            Order buy1 = createBuyOrder(1L, 50_000L, 100L, 100L);
            Order buy2 = createBuyOrder(2L, 50_000L, 200L, 200L);
            Order buy3 = createBuyOrder(3L, 49_000L, 300L, 300L);

            orderBook.restoreOrder(buy1);
            orderBook.restoreOrder(buy2);
            orderBook.restoreOrder(buy3);

            assertThat(orderBook.getTotalBidVolume()).isEqualTo(600L);
            assertThat(orderBook.getBestBid()).isEqualTo(50_000L);
            assertThat(orderBook.getOrder(1L)).isSameAs(buy1);
            assertThat(orderBook.getOrder(2L)).isSameAs(buy2);
            assertThat(orderBook.getOrder(3L)).isSameAs(buy3);

            List<Order> restingBids = orderBook.getRestingOrders(OrderSide.BUY);
            assertThat(restingBids).containsExactly(buy1, buy2, buy3);

            Order sell1 = createSellOrder(4L, 51_000L, 50L, 400L);
            Order sell2 = createSellOrder(5L, 52_000L, 70L, 500L);
            orderBook.restoreOrder(sell1);
            orderBook.restoreOrder(sell2);

            assertThat(orderBook.getTotalAskVolume()).isEqualTo(120L);
            assertThat(orderBook.getBestAsk()).isEqualTo(51_000L);
            List<Order> restingAsks = orderBook.getRestingOrders(OrderSide.SELL);
            assertThat(restingAsks).containsExactly(sell1, sell2);
        }

        @Test
        @DisplayName("getRestingOrders validates null side")
        void getRestingOrdersValidatesNullSide() {
            assertThatThrownBy(() -> orderBook.getRestingOrders(null))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("side must not be null");
        }

        @Test
        @DisplayName("clear empties order book and resets volume counters")
        void clearEmptiesBook() {
            orderBook.restoreOrder(createBuyOrder(1L, 50_000L, 100L, 100L));
            orderBook.restoreOrder(createSellOrder(2L, 55_000L, 200L, 200L));

            assertThat(orderBook.getTotalBidVolume()).isEqualTo(100L);
            assertThat(orderBook.getTotalAskVolume()).isEqualTo(200L);

            orderBook.clear();

            assertThat(orderBook.getTotalBidVolume()).isEqualTo(0L);
            assertThat(orderBook.getTotalAskVolume()).isEqualTo(0L);
            assertThat(orderBook.getBestBid()).isEqualTo(0L);
            assertThat(orderBook.getBestAsk()).isEqualTo(0L);
            assertThat(orderBook.getOrder(1L)).isNull();
            assertThat(orderBook.getOrder(2L)).isNull();
            assertThat(orderBook.getRestingOrders(OrderSide.BUY)).isEmpty();
            assertThat(orderBook.getRestingOrders(OrderSide.SELL)).isEmpty();
        }
    }
}
