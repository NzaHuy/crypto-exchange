package com.cryptoexchange.trading.orderbook;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.cryptoexchange.common.enums.OrderSide;
import com.cryptoexchange.common.enums.OrderStatus;
import com.cryptoexchange.common.enums.OrderType;
import com.cryptoexchange.common.enums.TimeInForce;
import com.cryptoexchange.common.model.Symbol;
import com.cryptoexchange.common.util.FixedPoint;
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
                    new Order(
                            10L,
                            UUID.randomUUID(),
                            UUID.randomUUID(),
                            SYMBOL,
                            OrderSide.BUY,
                            OrderType.MARKET,
                            TimeInForce.IOC,
                            60_000 * FixedPoint.SCALE,
                            FixedPoint.SCALE,
                            OrderStatus.NEW,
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
        @DisplayName("respects maxLevels limit parameter")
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
        }
    }
}
