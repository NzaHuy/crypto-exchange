package com.cryptoexchange.common.enums;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class OrderTypeValidationTest {

    @Test
    @DisplayName(
            "LIMIT order requires price, forbids stopPrice, and defaults null timeInForce to GTC")
    void shouldValidateLimitOrder() {
        BigDecimal price = new BigDecimal("65000.00");
        BigDecimal stopPrice = new BigDecimal("64000.00");

        assertThat(OrderType.LIMIT.validatePlacement(price, null, null)).isEqualTo(TimeInForce.GTC);
        assertThat(OrderType.LIMIT.validatePlacement(price, null, TimeInForce.IOC))
                .isEqualTo(TimeInForce.IOC);

        assertThatThrownBy(() -> OrderType.LIMIT.validatePlacement(null, null, TimeInForce.GTC))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("LIMIT orders require a non-null price");

        assertThatThrownBy(
                        () -> OrderType.LIMIT.validatePlacement(price, stopPrice, TimeInForce.GTC))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("LIMIT orders must not specify a stopPrice");
    }

    @Test
    @DisplayName(
            "MARKET order forbids price and stopPrice, forces IOC, and rejects non-IOC timeInForce")
    void shouldValidateMarketOrder() {
        BigDecimal price = new BigDecimal("65000.00");
        BigDecimal stopPrice = new BigDecimal("64000.00");

        assertThat(OrderType.MARKET.validatePlacement(null, null, null)).isEqualTo(TimeInForce.IOC);
        assertThat(OrderType.MARKET.validatePlacement(null, null, TimeInForce.IOC))
                .isEqualTo(TimeInForce.IOC);

        assertThatThrownBy(() -> OrderType.MARKET.validatePlacement(null, null, TimeInForce.GTC))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("MARKET orders only support IOC time-in-force");

        assertThatThrownBy(() -> OrderType.MARKET.validatePlacement(null, null, TimeInForce.FOK))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("MARKET orders only support IOC time-in-force");

        assertThatThrownBy(() -> OrderType.MARKET.validatePlacement(price, null, TimeInForce.IOC))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("MARKET orders must not specify a price");

        assertThatThrownBy(
                        () -> OrderType.MARKET.validatePlacement(null, stopPrice, TimeInForce.IOC))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("MARKET orders must not specify a stopPrice");
    }

    @Test
    @DisplayName(
            "STOP_LIMIT order requires both price and stopPrice, and defaults null timeInForce to GTC")
    void shouldValidateStopLimitOrder() {
        BigDecimal price = new BigDecimal("65000.00");
        BigDecimal stopPrice = new BigDecimal("64000.00");

        assertThat(OrderType.STOP_LIMIT.validatePlacement(price, stopPrice, null))
                .isEqualTo(TimeInForce.GTC);
        assertThat(OrderType.STOP_LIMIT.validatePlacement(price, stopPrice, TimeInForce.FOK))
                .isEqualTo(TimeInForce.FOK);

        assertThatThrownBy(
                        () -> OrderType.STOP_LIMIT.validatePlacement(price, null, TimeInForce.GTC))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("STOP_LIMIT orders require a non-null stopPrice");

        assertThatThrownBy(
                        () ->
                                OrderType.STOP_LIMIT.validatePlacement(
                                        null, stopPrice, TimeInForce.GTC))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("STOP_LIMIT orders require a non-null limit price");
    }
}
