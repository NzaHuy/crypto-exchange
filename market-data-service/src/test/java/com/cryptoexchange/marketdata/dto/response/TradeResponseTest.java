package com.cryptoexchange.marketdata.dto.response;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.cryptoexchange.common.enums.OrderSide;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class TradeResponseTest {

    @Test
    @DisplayName("TradeResponse.of computes isBuyerMaker correctly for BUY and SELL maker sides")
    void tradeResponseOf_computesIsBuyerMaker() {
        UUID id = UUID.randomUUID();
        Instant now = Instant.now();

        TradeResponse buyMaker =
                TradeResponse.of(
                        id,
                        101L,
                        "BTC_USDT",
                        new BigDecimal("65000.50"),
                        new BigDecimal("1.00000000"),
                        new BigDecimal("65000.50000000"),
                        now,
                        OrderSide.BUY);

        assertThat(buyMaker.isBuyerMaker()).isTrue();
        assertThat(buyMaker.makerSide()).isEqualTo(OrderSide.BUY);

        TradeResponse sellMaker =
                TradeResponse.of(
                        id,
                        102L,
                        "BTC_USDT",
                        new BigDecimal("65000.50"),
                        new BigDecimal("1.00000000"),
                        new BigDecimal("65000.50000000"),
                        now,
                        OrderSide.SELL);

        assertThat(sellMaker.isBuyerMaker()).isFalse();
        assertThat(sellMaker.makerSide()).isEqualTo(OrderSide.SELL);
    }

    @Test
    @DisplayName("Constructor enforces non-null invariants")
    void constructor_nullChecks() {
        UUID id = UUID.randomUUID();
        Instant now = Instant.now();
        BigDecimal num = new BigDecimal("1.00");

        assertThatThrownBy(
                        () ->
                                new TradeResponse(
                                        null,
                                        1L,
                                        "BTC_USDT",
                                        num,
                                        num,
                                        num,
                                        now,
                                        OrderSide.BUY,
                                        true))
                .isInstanceOf(NullPointerException.class);

        assertThatThrownBy(
                        () ->
                                new TradeResponse(
                                        id, 1L, null, num, num, num, now, OrderSide.BUY, true))
                .isInstanceOf(NullPointerException.class);

        assertThatThrownBy(
                        () ->
                                new TradeResponse(
                                        id,
                                        1L,
                                        "BTC_USDT",
                                        null,
                                        num,
                                        num,
                                        now,
                                        OrderSide.BUY,
                                        true))
                .isInstanceOf(NullPointerException.class);

        assertThatThrownBy(
                        () ->
                                new TradeResponse(
                                        id,
                                        1L,
                                        "BTC_USDT",
                                        num,
                                        null,
                                        num,
                                        now,
                                        OrderSide.BUY,
                                        true))
                .isInstanceOf(NullPointerException.class);

        assertThatThrownBy(
                        () ->
                                new TradeResponse(
                                        id,
                                        1L,
                                        "BTC_USDT",
                                        num,
                                        num,
                                        null,
                                        now,
                                        OrderSide.BUY,
                                        true))
                .isInstanceOf(NullPointerException.class);

        assertThatThrownBy(
                        () ->
                                new TradeResponse(
                                        id,
                                        1L,
                                        "BTC_USDT",
                                        num,
                                        num,
                                        num,
                                        null,
                                        OrderSide.BUY,
                                        true))
                .isInstanceOf(NullPointerException.class);

        assertThatThrownBy(
                        () -> new TradeResponse(id, 1L, "BTC_USDT", num, num, num, now, null, true))
                .isInstanceOf(NullPointerException.class);
    }
}
