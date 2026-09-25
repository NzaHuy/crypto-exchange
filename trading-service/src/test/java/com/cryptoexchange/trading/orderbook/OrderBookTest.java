package com.cryptoexchange.trading.orderbook;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.cryptoexchange.common.enums.OrderSide;
import com.cryptoexchange.common.enums.OrderStatus;
import com.cryptoexchange.common.model.Symbol;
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

    private Order createBuyOrder(long orderId, long price, long quantity, long timestamp) {
        return new Order(
                orderId,
                UUID.randomUUID(),
                UUID.randomUUID(),
                OrderSide.BUY,
                price,
                quantity,
                timestamp);
    }

    private Order createSellOrder(long orderId, long price, long quantity, long timestamp) {
        return new Order(
                orderId,
                UUID.randomUUID(),
                UUID.randomUUID(),
                OrderSide.SELL,
                price,
                quantity,
                timestamp);
    }

    @Nested
    @DisplayName("add resting limit order")
    class AddOrderTests {

        @Test
        @DisplayName("bids are sorted descending (highest price first)")
        void bidsSortedDescending() {
            orderBook.addRestingOrder(createBuyOrder(1L, 60_000_00000000L, 100_000_000L, 100L));
            orderBook.addRestingOrder(createBuyOrder(2L, 62_000_00000000L, 100_000_000L, 200L));
            orderBook.addRestingOrder(createBuyOrder(3L, 61_000_00000000L, 100_000_000L, 300L));

            assertThat(orderBook.getBestBid()).isEqualTo(62_000_00000000L);
            assertThat(orderBook.bidLevelsCount()).isEqualTo(3);

            OrderBookDepth depth = orderBook.getDepth(10);
            assertThat(depth.bids())
                    .extracting(PriceLevelView::price)
                    .containsExactly(62_000_00000000L, 61_000_00000000L, 60_000_00000000L);
        }

        @Test
        @DisplayName("asks are sorted ascending (lowest price first)")
        void asksSortedAscending() {
            orderBook.addRestingOrder(createSellOrder(1L, 65_000_00000000L, 100_000_000L, 100L));
            orderBook.addRestingOrder(createSellOrder(2L, 63_000_00000000L, 100_000_000L, 200L));
            orderBook.addRestingOrder(createSellOrder(3L, 64_000_00000000L, 100_000_000L, 300L));

            assertThat(orderBook.getBestAsk()).isEqualTo(63_000_00000000L);
            assertThat(orderBook.askLevelsCount()).isEqualTo(3);

            OrderBookDepth depth = orderBook.getDepth(10);
            assertThat(depth.asks())
                    .extracting(PriceLevelView::price)
                    .containsExactly(63_000_00000000L, 64_000_00000000L, 65_000_00000000L);
        }

        @Test
        @DisplayName("multiple orders at the same price maintain FIFO priority")
        void samePriceLevelMaintainsFIFO() {
            Order o1 = createBuyOrder(1L, 60_000_00000000L, 100_000_000L, 100L);
            Order o2 = createBuyOrder(2L, 60_000_00000000L, 200_000_000L, 200L);
            Order o3 = createBuyOrder(3L, 60_000_00000000L, 300_000_000L, 300L);

            orderBook.addRestingOrder(o1);
            orderBook.addRestingOrder(o2);
            orderBook.addRestingOrder(o3);

            assertThat(orderBook.bidLevelsCount()).isEqualTo(1);
            assertThat(orderBook.totalOrdersCount()).isEqualTo(3);

            PriceLevelView level = orderBook.getDepth(10).bids().get(0);
            assertThat(level.price()).isEqualTo(60_000_00000000L);
            assertThat(level.totalVolume()).isEqualTo(600_000_000L);
            assertThat(level.orderCount()).isEqualTo(3);

            // FIFO pointers
            assertThat(o1.next).isSameAs(o2);
            assertThat(o2.next).isSameAs(o3);
        }

        @Test
        @DisplayName("rejects duplicate orderId")
        void rejectsDuplicateOrderId() {
            Order o1 = createBuyOrder(1L, 60_000_00000000L, 100_000_000L, 100L);
            Order o2 = createBuyOrder(1L, 61_000_00000000L, 200_000_000L, 200L);

            assertThat(orderBook.addRestingOrder(o1)).isTrue();
            assertThat(orderBook.addRestingOrder(o2)).isFalse();
            assertThat(orderBook.totalOrdersCount()).isEqualTo(1);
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
            Order o1 = createBuyOrder(1L, 60_000_00000000L, 100_000_000L, 100L);
            orderBook.addRestingOrder(o1);

            Order cancelled = orderBook.cancelOrder(1L);

            assertThat(cancelled).isSameAs(o1);
            assertThat(cancelled.getStatus()).isEqualTo(OrderStatus.CANCELLED);
            assertThat(cancelled.getBucket()).isNull();
            assertThat(orderBook.getOrder(1L)).isNull();
            assertThat(orderBook.totalOrdersCount()).isEqualTo(0);
        }

        @Test
        @DisplayName("cancel cleans up empty price level from RBTreeMap")
        void cleansUpEmptyPriceLevel() {
            orderBook.addRestingOrder(createBuyOrder(1L, 60_000_00000000L, 100_000_000L, 100L));
            orderBook.addRestingOrder(createBuyOrder(2L, 62_000_00000000L, 100_000_000L, 200L));

            assertThat(orderBook.bidLevelsCount()).isEqualTo(2);

            // Cancel the only order at 62,000
            orderBook.cancelOrder(2L);

            assertThat(orderBook.bidLevelsCount()).isEqualTo(1);
            assertThat(orderBook.getBestBid()).isEqualTo(60_000_00000000L);
            assertThat(orderBook.getDepth(10).bids())
                    .extracting(PriceLevelView::price)
                    .containsExactly(60_000_00000000L);
        }

        @Test
        @DisplayName(
                "cancelling one order among multiple at same price retains remaining orders and updates volume")
        void cancelsOrderRetainingOthersAtSamePrice() {
            Order o1 = createBuyOrder(1L, 60_000_00000000L, 100_000_000L, 100L);
            Order o2 = createBuyOrder(2L, 60_000_00000000L, 200_000_000L, 200L);
            Order o3 = createBuyOrder(3L, 60_000_00000000L, 300_000_000L, 300L);

            orderBook.addRestingOrder(o1);
            orderBook.addRestingOrder(o2);
            orderBook.addRestingOrder(o3);

            orderBook.cancelOrder(2L);

            assertThat(orderBook.bidLevelsCount()).isEqualTo(1);
            assertThat(orderBook.totalOrdersCount()).isEqualTo(2);

            PriceLevelView level = orderBook.getDepth(10).bids().get(0);
            assertThat(level.totalVolume()).isEqualTo(400_000_000L);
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
            orderBook.addRestingOrder(createSellOrder(1L, 65_000_00000000L, 100_000_000L, 100L));
            assertThat(orderBook.askLevelsCount()).isEqualTo(1);
            assertThat(orderBook.getBestAsk()).isEqualTo(65_000_00000000L);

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
                        createBuyOrder(i, (50_000 + i) * 100_000_000L, 100_000_000L, i));
                orderBook.addRestingOrder(
                        createSellOrder(100 + i, (70_000 + i) * 100_000_000L, 100_000_000L, i));
            }

            OrderBookDepth depth = orderBook.getDepth(5);
            assertThat(depth.bids()).hasSize(5);
            assertThat(depth.asks()).hasSize(5);

            // Bids top 5 highest
            assertThat(depth.bids().get(0).price()).isEqualTo(50_020L * 100_000_000L);
            // Asks top 5 lowest
            assertThat(depth.asks().get(0).price()).isEqualTo(70_001L * 100_000_000L);
        }
    }
}
