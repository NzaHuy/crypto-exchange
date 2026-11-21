package com.cryptoexchange.trading.orderbook;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.cryptoexchange.common.enums.OrderSide;
import com.cryptoexchange.common.enums.OrderStatus;
import com.cryptoexchange.common.model.Symbol;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class StopOrderBookTest {

    private static final Symbol SYMBOL = Symbol.of("BTC_USDT");
    private StopOrderBook book;

    @BeforeEach
    void setUp() {
        book = new StopOrderBook(SYMBOL);
    }

    private Order createStopBuy(long orderId, long limitPrice, long stopPrice, long quantity) {
        return Order.stopLimit(
                orderId,
                UUID.randomUUID(),
                UUID.randomUUID(),
                SYMBOL,
                OrderSide.BUY,
                limitPrice,
                stopPrice,
                quantity,
                100L + orderId);
    }

    private Order createStopSell(long orderId, long limitPrice, long stopPrice, long quantity) {
        return Order.stopLimit(
                orderId,
                UUID.randomUUID(),
                UUID.randomUUID(),
                SYMBOL,
                OrderSide.SELL,
                limitPrice,
                stopPrice,
                quantity,
                100L + orderId);
    }

    @Test
    @DisplayName("constructor validates symbol")
    void constructorValidations() {
        assertThatThrownBy(() -> new StopOrderBook(null)).isInstanceOf(NullPointerException.class);
        assertThat(book.getSymbol()).isEqualTo(SYMBOL);
        assertThat(book.totalOrdersCount()).isEqualTo(0);
        assertThat(book.getTotalBidVolume()).isEqualTo(0L);
        assertThat(book.getTotalAskVolume()).isEqualTo(0L);
    }

    @Test
    @DisplayName("addStopOrder validates input invariants")
    void addStopOrderValidations() {
        assertThatThrownBy(() -> book.addStopOrder(null))
                .isInstanceOf(IllegalArgumentException.class);

        Order foreignSymbol =
                Order.stopLimit(
                        1L,
                        UUID.randomUUID(),
                        UUID.randomUUID(),
                        Symbol.of("ETH_USDT"),
                        OrderSide.BUY,
                        3000L,
                        2900L,
                        100L,
                        100L);
        assertThatThrownBy(() -> book.addStopOrder(foreignSymbol))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("does not match stop order book symbol");

        Order limitOrder =
                new Order(
                        2L,
                        UUID.randomUUID(),
                        UUID.randomUUID(),
                        SYMBOL,
                        OrderSide.BUY,
                        50_000L,
                        100L,
                        100L);
        assertThatThrownBy(() -> book.addStopOrder(limitOrder))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Only STOP_LIMIT orders can be added");

        Order duplicate1 = createStopBuy(3L, 60_000L, 59_000L, 100L);
        Order duplicate2 = createStopBuy(3L, 60_000L, 59_000L, 100L);
        book.addStopOrder(duplicate1);
        assertThatThrownBy(() -> book.addStopOrder(duplicate2))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Duplicate orderId: 3");
    }

    @Test
    @DisplayName("addStopOrder stores stop-bids in min-heap and stop-asks in max-heap")
    void addBidsAndAsksPriorityHeaps() {
        Order buy1 = createStopBuy(1L, 65_000L, 62_000L, 10L);
        Order buy2 = createStopBuy(2L, 64_000L, 61_000L, 20L);
        book.addStopOrder(buy1);
        book.addStopOrder(buy2);

        assertThat(book.stopBidLevelsCount()).isEqualTo(2);
        assertThat(book.getMinStopBidPrice())
                .isEqualTo(61_000L); // Min-heap: lowest stopPrice at top
        assertThat(book.getTotalBidVolume()).isEqualTo(30L);

        Order sell1 = createStopSell(3L, 55_000L, 58_000L, 15L);
        Order sell2 = createStopSell(4L, 54_000L, 59_000L, 25L);
        book.addStopOrder(sell1);
        book.addStopOrder(sell2);

        assertThat(book.stopAskLevelsCount()).isEqualTo(2);
        assertThat(book.getMaxStopAskPrice())
                .isEqualTo(59_000L); // Max-heap: highest stopPrice at top
        assertThat(book.getTotalAskVolume()).isEqualTo(40L);

        assertThat(book.totalOrdersCount()).isEqualTo(4);
        book.validateInvariants();
    }

    @Test
    @DisplayName("cancelOrder unlinks order in O(1) time and updates status and volume")
    void cancelOrderRemovesAndUpdatesStatus() {
        Order buy = createStopBuy(1L, 65_000L, 62_000L, 10L);
        book.addStopOrder(buy);

        assertThat(book.cancelOrder(999L)).isNull();

        Order cancelled = book.cancelOrder(1L);
        assertThat(cancelled).isSameAs(buy);
        assertThat(cancelled.getStatus()).isEqualTo(OrderStatus.CANCELLED);
        assertThat(book.totalOrdersCount()).isEqualTo(0);
        assertThat(book.getTotalBidVolume()).isEqualTo(0L);
        assertThat(book.getOrder(1L)).isNull();
        book.validateInvariants();
    }

    @Test
    @DisplayName("pollTriggeredBids drains crossed stop-bids in ascending order")
    void pollTriggeredBidsAscendingOrder() {
        Order buyLow = createStopBuy(1L, 65_000L, 61_000L, 10L);
        Order buyHigh = createStopBuy(2L, 66_000L, 63_000L, 20L);
        Order buyUncrossed = createStopBuy(3L, 67_000L, 65_000L, 30L);

        book.addStopOrder(buyLow);
        book.addStopOrder(buyHigh);
        book.addStopOrder(buyUncrossed);

        List<Order> triggered = new ArrayList<>();
        // Price rises to 64,000: crosses 61,000 and 63,000, but not 65,000
        book.pollTriggeredBids(64_000L, triggered);

        assertThat(triggered).containsExactly(buyLow, buyHigh);
        assertThat(book.totalOrdersCount()).isEqualTo(1);
        assertThat(book.getTotalBidVolume()).isEqualTo(30L);
        assertThat(book.getOrder(1L)).isNull();
        assertThat(book.getOrder(2L)).isNull();
        assertThat(book.getOrder(3L)).isSameAs(buyUncrossed);
        book.validateInvariants();
    }

    @Test
    @DisplayName("pollTriggeredAsks drains crossed stop-asks in descending order")
    void pollTriggeredAsksDescendingOrder() {
        Order sellHigh = createStopSell(1L, 57_000L, 59_000L, 10L);
        Order sellLow = createStopSell(2L, 55_000L, 57_000L, 20L);
        Order sellUncrossed = createStopSell(3L, 53_000L, 55_000L, 30L);

        book.addStopOrder(sellHigh);
        book.addStopOrder(sellLow);
        book.addStopOrder(sellUncrossed);

        List<Order> triggered = new ArrayList<>();
        // Price drops to 56,000: crosses 59,000 and 57,000, but not 55,000
        book.pollTriggeredAsks(56_000L, triggered);

        assertThat(triggered).containsExactly(sellHigh, sellLow);
        assertThat(book.totalOrdersCount()).isEqualTo(1);
        assertThat(book.getTotalAskVolume()).isEqualTo(30L);
        assertThat(book.getOrder(1L)).isNull();
        assertThat(book.getOrder(2L)).isNull();
        assertThat(book.getOrder(3L)).isSameAs(sellUncrossed);
        book.validateInvariants();
    }
}
