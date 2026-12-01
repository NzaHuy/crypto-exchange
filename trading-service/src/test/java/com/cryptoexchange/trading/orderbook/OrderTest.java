package com.cryptoexchange.trading.orderbook;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.cryptoexchange.common.enums.OrderSide;
import com.cryptoexchange.common.enums.OrderStatus;
import com.cryptoexchange.common.enums.OrderType;
import com.cryptoexchange.common.enums.TimeInForce;
import com.cryptoexchange.common.model.Symbol;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class OrderTest {

    private static final Symbol SYMBOL = Symbol.of("BTC_USDT");

    @Test
    @DisplayName(
            "stopLimit factory method creates order with UNTRIGGERED status and STOP_LIMIT type")
    void stopLimitFactoryMethod() {
        UUID externalOrderId = UUID.randomUUID();
        UUID userId = UUID.randomUUID();
        long timestamp = 1700000000000L;

        Order order =
                Order.stopLimit(
                        10L,
                        externalOrderId,
                        userId,
                        SYMBOL,
                        OrderSide.BUY,
                        60_000L,
                        59_000L,
                        100L,
                        timestamp);

        assertThat(order.getOrderId()).isEqualTo(10L);
        assertThat(order.getExternalOrderId()).isEqualTo(externalOrderId);
        assertThat(order.getUserId()).isEqualTo(userId);
        assertThat(order.getSymbol()).isEqualTo(SYMBOL);
        assertThat(order.getSide()).isEqualTo(OrderSide.BUY);
        assertThat(order.getType()).isEqualTo(OrderType.STOP_LIMIT);
        assertThat(order.getTimeInForce()).isEqualTo(TimeInForce.GTC);
        assertThat(order.getPrice()).isEqualTo(60_000L);
        assertThat(order.getStopPrice()).isEqualTo(59_000L);
        assertThat(order.getInitialQuantity()).isEqualTo(100L);
        assertThat(order.getRemainingQuantity()).isEqualTo(100L);
        assertThat(order.getStatus()).isEqualTo(OrderStatus.UNTRIGGERED);
        assertThat(order.getTimestamp()).isEqualTo(timestamp);
        assertThat(order.isStopLimit()).isTrue();
        assertThat(order.isLimit()).isFalse();
        assertThat(order.isMarket()).isFalse();
    }

    @Test
    @DisplayName("convertToLimit transitions STOP_LIMIT order to LIMIT and TRIGGERED")
    void convertToLimitSuccess() {
        Order order =
                Order.stopLimit(
                        10L,
                        UUID.randomUUID(),
                        UUID.randomUUID(),
                        SYMBOL,
                        OrderSide.BUY,
                        60_000L,
                        59_000L,
                        100L,
                        100L);

        order.convertToLimit();

        assertThat(order.getType()).isEqualTo(OrderType.LIMIT);
        assertThat(order.getStatus()).isEqualTo(OrderStatus.TRIGGERED);
        assertThat(order.isLimit()).isTrue();
        assertThat(order.isStopLimit()).isFalse();
    }

    @Test
    @DisplayName("convertToLimit fails on non-STOP_LIMIT order")
    void convertToLimitFailsOnNonStopLimit() {
        Order limitOrder =
                new Order(
                        1L,
                        UUID.randomUUID(),
                        UUID.randomUUID(),
                        SYMBOL,
                        OrderSide.BUY,
                        60_000L,
                        100L,
                        100L);

        assertThatThrownBy(limitOrder::convertToLimit)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Only STOP_LIMIT orders can be converted to LIMIT");
    }

    @Test
    @DisplayName("constructor validates stop-limit and pricing invariants")
    void constructorValidations() {
        UUID externalOrderId = UUID.randomUUID();
        UUID userId = UUID.randomUUID();

        // Non-positive orderId
        assertThatThrownBy(
                        () ->
                                new Order(
                                        0L,
                                        externalOrderId,
                                        userId,
                                        SYMBOL,
                                        OrderSide.BUY,
                                        OrderType.STOP_LIMIT,
                                        TimeInForce.GTC,
                                        60_000L,
                                        59_000L,
                                        100L,
                                        OrderStatus.UNTRIGGERED,
                                        100L))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("orderId must be positive");

        // STOP_LIMIT with non-positive stopPrice
        assertThatThrownBy(
                        () ->
                                new Order(
                                        1L,
                                        externalOrderId,
                                        userId,
                                        SYMBOL,
                                        OrderSide.BUY,
                                        OrderType.STOP_LIMIT,
                                        TimeInForce.GTC,
                                        60_000L,
                                        0L,
                                        100L,
                                        OrderStatus.UNTRIGGERED,
                                        100L))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("STOP_LIMIT orders must have positive stopPrice");

        // STOP_LIMIT with non-positive price
        assertThatThrownBy(
                        () ->
                                new Order(
                                        1L,
                                        externalOrderId,
                                        userId,
                                        SYMBOL,
                                        OrderSide.BUY,
                                        OrderType.STOP_LIMIT,
                                        TimeInForce.GTC,
                                        0L,
                                        59_000L,
                                        100L,
                                        OrderStatus.UNTRIGGERED,
                                        100L))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("STOP_LIMIT orders must have positive price");

        // STOP_LIMIT with non-UNTRIGGERED status
        assertThatThrownBy(
                        () ->
                                new Order(
                                        1L,
                                        externalOrderId,
                                        userId,
                                        SYMBOL,
                                        OrderSide.BUY,
                                        OrderType.STOP_LIMIT,
                                        TimeInForce.GTC,
                                        60_000L,
                                        59_000L,
                                        100L,
                                        OrderStatus.NEW,
                                        100L))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("STOP_LIMIT orders must have UNTRIGGERED status on creation");

        // LIMIT with non-zero stopPrice
        assertThatThrownBy(
                        () ->
                                new Order(
                                        1L,
                                        externalOrderId,
                                        userId,
                                        SYMBOL,
                                        OrderSide.BUY,
                                        OrderType.LIMIT,
                                        TimeInForce.GTC,
                                        60_000L,
                                        59_000L,
                                        100L,
                                        OrderStatus.NEW,
                                        100L))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("LIMIT orders must not specify stopPrice");

        // MARKET with non-zero stopPrice
        assertThatThrownBy(
                        () ->
                                new Order(
                                        1L,
                                        externalOrderId,
                                        userId,
                                        SYMBOL,
                                        OrderSide.BUY,
                                        OrderType.MARKET,
                                        TimeInForce.IOC,
                                        0L,
                                        59_000L,
                                        100L,
                                        OrderStatus.NEW,
                                        100L))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("MARKET orders must not specify stopPrice");
    }

    @Test
    @DisplayName("triggerTimestamp getter and setter manage trigger timestamp")
    void triggerTimestampGetterAndSetter() {
        Order order =
                Order.stopLimit(
                        1L,
                        UUID.randomUUID(),
                        UUID.randomUUID(),
                        SYMBOL,
                        OrderSide.BUY,
                        60_000L,
                        59_500L,
                        100L,
                        1700000000000L);
        assertThat(order.getTriggerTimestamp()).isNull();

        Instant now = Instant.now();
        order.setTriggerTimestamp(now);
        assertThat(order.getTriggerTimestamp()).isEqualTo(now);
    }

    @Test
    @DisplayName("restore creates order with specified remaining quantity and status")
    void restoreOrderSuccess() {
        UUID extId = UUID.randomUUID();
        UUID userId = UUID.randomUUID();
        Order order =
                Order.restore(
                        42L,
                        extId,
                        userId,
                        SYMBOL,
                        OrderSide.BUY,
                        OrderType.LIMIT,
                        TimeInForce.GTC,
                        50_000L,
                        0L,
                        100L,
                        60L,
                        OrderStatus.PARTIALLY_FILLED,
                        123456789L);

        assertThat(order.getOrderId()).isEqualTo(42L);
        assertThat(order.getExternalOrderId()).isEqualTo(extId);
        assertThat(order.getUserId()).isEqualTo(userId);
        assertThat(order.getSymbol()).isEqualTo(SYMBOL);
        assertThat(order.getSide()).isEqualTo(OrderSide.BUY);
        assertThat(order.getType()).isEqualTo(OrderType.LIMIT);
        assertThat(order.getTimeInForce()).isEqualTo(TimeInForce.GTC);
        assertThat(order.getPrice()).isEqualTo(50_000L);
        assertThat(order.getInitialQuantity()).isEqualTo(100L);
        assertThat(order.getRemainingQuantity()).isEqualTo(60L);
        assertThat(order.getStatus()).isEqualTo(OrderStatus.PARTIALLY_FILLED);
        assertThat(order.getTimestamp()).isEqualTo(123456789L);
    }

    @Test
    @DisplayName("restore permits LIMIT order originating from triggered STOP_LIMIT with stopPrice")
    void restoreTriggeredStopLimitOrderSuccess() {
        UUID extId = UUID.randomUUID();
        UUID userId = UUID.randomUUID();
        Order order =
                Order.restore(
                        43L,
                        extId,
                        userId,
                        SYMBOL,
                        OrderSide.SELL,
                        OrderType.LIMIT,
                        TimeInForce.GTC,
                        50_000L,
                        50_500L,
                        100L,
                        40L,
                        OrderStatus.PARTIALLY_FILLED,
                        123456790L);

        assertThat(order.getType()).isEqualTo(OrderType.LIMIT);
        assertThat(order.getStopPrice()).isEqualTo(50_500L);
        assertThat(order.getRemainingQuantity()).isEqualTo(40L);
        assertThat(order.getStatus()).isEqualTo(OrderStatus.PARTIALLY_FILLED);
    }

    @Test
    @DisplayName("restore rejects invalid remaining quantity")
    void restoreOrderValidatesRemainingQuantity() {
        UUID extId = UUID.randomUUID();
        UUID userId = UUID.randomUUID();

        assertThatThrownBy(
                        () ->
                                Order.restore(
                                        42L,
                                        extId,
                                        userId,
                                        SYMBOL,
                                        OrderSide.BUY,
                                        OrderType.LIMIT,
                                        TimeInForce.GTC,
                                        50_000L,
                                        0L,
                                        100L,
                                        0L,
                                        OrderStatus.PARTIALLY_FILLED,
                                        123456789L))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("remainingQuantity must be between 1 and initialQuantity");

        assertThatThrownBy(
                        () ->
                                Order.restore(
                                        42L,
                                        extId,
                                        userId,
                                        SYMBOL,
                                        OrderSide.BUY,
                                        OrderType.LIMIT,
                                        TimeInForce.GTC,
                                        50_000L,
                                        0L,
                                        100L,
                                        150L,
                                        OrderStatus.PARTIALLY_FILLED,
                                        123456789L))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("remainingQuantity must be between 1 and initialQuantity");
    }
}
