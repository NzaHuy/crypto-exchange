package com.cryptoexchange.common.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.cryptoexchange.common.enums.OrderSide;
import com.cryptoexchange.common.enums.OrderType;
import com.cryptoexchange.common.enums.TimeInForce;
import com.cryptoexchange.common.event.OrderSpecification;
import com.cryptoexchange.common.model.Symbol;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class PlaceOrderCommandTest {

    @Test
    @DisplayName("PlaceOrderCommand implements OrderCommand and OrderSpecification")
    void shouldImplementInterfaces() {
        PlaceOrderCommand cmd =
                new PlaceOrderCommand(
                        UUID.randomUUID(),
                        Instant.now(),
                        "trace-1",
                        UUID.randomUUID(),
                        UUID.randomUUID(),
                        "client-1",
                        Symbol.of("BTC_USDT"),
                        OrderSide.BUY,
                        OrderType.LIMIT,
                        new BigDecimal("65000.00"),
                        new BigDecimal("1.00"),
                        TimeInForce.GTC,
                        null);

        assertThat(cmd).isInstanceOf(OrderCommand.class);
        assertThat(cmd).isInstanceOf(OrderSpecification.class);
        assertThat(cmd.symbol()).isEqualTo(Symbol.of("BTC_USDT"));
        assertThat(cmd.side()).isEqualTo(OrderSide.BUY);
        assertThat(cmd.type()).isEqualTo(OrderType.LIMIT);
        assertThat(cmd.price()).isEqualTo(new BigDecimal("65000.00"));
        assertThat(cmd.quantity()).isEqualTo(new BigDecimal("1.00"));
        assertThat(cmd.timeInForce()).isEqualTo(TimeInForce.GTC);
        assertThat(cmd.stopPrice()).isNull();
    }

    @Test
    @DisplayName("PlaceOrderCommand constructor accepts string symbol via overload")
    void shouldAcceptStringSymbolOverload() {
        PlaceOrderCommand cmd =
                new PlaceOrderCommand(
                        UUID.randomUUID(),
                        Instant.now(),
                        "trace-1",
                        UUID.randomUUID(),
                        UUID.randomUUID(),
                        "client-1",
                        "ETH_USDT",
                        OrderSide.SELL,
                        OrderType.LIMIT,
                        new BigDecimal("3500.00"),
                        new BigDecimal("2.50"),
                        null,
                        null);

        assertThat(cmd.symbol()).isEqualTo(Symbol.of("ETH_USDT"));
        assertThat(cmd.timeInForce()).isEqualTo(TimeInForce.GTC);
    }

    @Test
    @DisplayName("PlaceOrderCommand enforces non-null required fields")
    void shouldEnforceNonNullFields() {
        UUID cmdId = UUID.randomUUID();
        Instant now = Instant.now();
        UUID orderId = UUID.randomUUID();
        UUID userId = UUID.randomUUID();
        Symbol symbol = Symbol.of("BTC_USDT");
        BigDecimal qty = new BigDecimal("1.00");

        assertThatThrownBy(
                        () ->
                                new PlaceOrderCommand(
                                        null,
                                        now,
                                        null,
                                        orderId,
                                        userId,
                                        null,
                                        symbol,
                                        OrderSide.BUY,
                                        OrderType.LIMIT,
                                        BigDecimal.ONE,
                                        qty,
                                        null,
                                        null))
                .isInstanceOf(NullPointerException.class)
                .hasMessageContaining("commandId");

        assertThatThrownBy(
                        () ->
                                new PlaceOrderCommand(
                                        cmdId,
                                        null,
                                        null,
                                        orderId,
                                        userId,
                                        null,
                                        symbol,
                                        OrderSide.BUY,
                                        OrderType.LIMIT,
                                        BigDecimal.ONE,
                                        qty,
                                        null,
                                        null))
                .isInstanceOf(NullPointerException.class)
                .hasMessageContaining("timestamp");

        assertThatThrownBy(
                        () ->
                                new PlaceOrderCommand(
                                        cmdId,
                                        now,
                                        null,
                                        null,
                                        userId,
                                        null,
                                        symbol,
                                        OrderSide.BUY,
                                        OrderType.LIMIT,
                                        BigDecimal.ONE,
                                        qty,
                                        null,
                                        null))
                .isInstanceOf(NullPointerException.class)
                .hasMessageContaining("orderId");

        assertThatThrownBy(
                        () ->
                                new PlaceOrderCommand(
                                        cmdId,
                                        now,
                                        null,
                                        orderId,
                                        null,
                                        null,
                                        symbol,
                                        OrderSide.BUY,
                                        OrderType.LIMIT,
                                        BigDecimal.ONE,
                                        qty,
                                        null,
                                        null))
                .isInstanceOf(NullPointerException.class)
                .hasMessageContaining("userId");

        assertThatThrownBy(
                        () ->
                                new PlaceOrderCommand(
                                        cmdId,
                                        now,
                                        null,
                                        orderId,
                                        userId,
                                        null,
                                        (Symbol) null,
                                        OrderSide.BUY,
                                        OrderType.LIMIT,
                                        BigDecimal.ONE,
                                        qty,
                                        null,
                                        null))
                .isInstanceOf(NullPointerException.class)
                .hasMessageContaining("symbol");

        assertThatThrownBy(
                        () ->
                                new PlaceOrderCommand(
                                        cmdId,
                                        now,
                                        null,
                                        orderId,
                                        userId,
                                        null,
                                        symbol,
                                        null,
                                        OrderType.LIMIT,
                                        BigDecimal.ONE,
                                        qty,
                                        null,
                                        null))
                .isInstanceOf(NullPointerException.class)
                .hasMessageContaining("side");

        assertThatThrownBy(
                        () ->
                                new PlaceOrderCommand(
                                        cmdId,
                                        now,
                                        null,
                                        orderId,
                                        userId,
                                        null,
                                        symbol,
                                        OrderSide.BUY,
                                        null,
                                        BigDecimal.ONE,
                                        qty,
                                        null,
                                        null))
                .isInstanceOf(NullPointerException.class)
                .hasMessageContaining("type");

        assertThatThrownBy(
                        () ->
                                new PlaceOrderCommand(
                                        cmdId,
                                        now,
                                        null,
                                        orderId,
                                        userId,
                                        null,
                                        symbol,
                                        OrderSide.BUY,
                                        OrderType.LIMIT,
                                        BigDecimal.ONE,
                                        null,
                                        null,
                                        null))
                .isInstanceOf(NullPointerException.class)
                .hasMessageContaining("quantity");
    }

    @Test
    @DisplayName("PlaceOrderCommand delegates validation to OrderType")
    void shouldDelegateValidationToOrderType() {
        UUID cmdId = UUID.randomUUID();
        Instant now = Instant.now();
        UUID orderId = UUID.randomUUID();
        UUID userId = UUID.randomUUID();
        Symbol symbol = Symbol.of("BTC_USDT");

        PlaceOrderCommand market =
                new PlaceOrderCommand(
                        cmdId,
                        now,
                        null,
                        orderId,
                        userId,
                        null,
                        symbol,
                        OrderSide.BUY,
                        OrderType.MARKET,
                        null,
                        BigDecimal.ONE,
                        null,
                        null);
        assertThat(market.timeInForce()).isEqualTo(TimeInForce.IOC);

        assertThatThrownBy(
                        () ->
                                new PlaceOrderCommand(
                                        cmdId,
                                        now,
                                        null,
                                        orderId,
                                        userId,
                                        null,
                                        symbol,
                                        OrderSide.BUY,
                                        OrderType.MARKET,
                                        BigDecimal.TEN,
                                        BigDecimal.ONE,
                                        null,
                                        null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("MARKET orders must not specify a price");
    }
}
