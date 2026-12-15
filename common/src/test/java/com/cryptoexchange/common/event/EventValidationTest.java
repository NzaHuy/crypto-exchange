package com.cryptoexchange.common.event;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.cryptoexchange.common.enums.CancellationReason;
import com.cryptoexchange.common.enums.CandleInterval;
import com.cryptoexchange.common.enums.ErrorCode;
import com.cryptoexchange.common.enums.OrderSide;
import com.cryptoexchange.common.enums.OrderStatus;
import com.cryptoexchange.common.enums.OrderType;
import com.cryptoexchange.common.enums.TimeInForce;
import com.cryptoexchange.common.model.Asset;
import com.cryptoexchange.common.model.Symbol;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class EventValidationTest {

    private final UUID eventId = UUID.randomUUID();
    private final Instant now = Instant.now();
    private final UUID orderId = UUID.randomUUID();
    private final UUID userId = UUID.randomUUID();
    private final Symbol symbol = Symbol.of("BTC_USDT");

    @Test
    void shouldRejectInvalidDepthUpdateIdAndLevels() {
        assertThatThrownBy(
                        () ->
                                new DepthUpdateEvent(
                                        eventId, now, null, symbol, 0, List.of(), List.of()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("lastUpdateId");
        assertThatThrownBy(() -> new DepthUpdateEvent.Level(BigDecimal.ZERO, BigDecimal.ONE))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("positive price");
        assertThatThrownBy(() -> new DepthUpdateEvent.Level(BigDecimal.ONE, new BigDecimal("-0.1")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("nonnegative quantity");
    }

    @Test
    @DisplayName("TradeExecutedEvent validates required fields and numeric invariants")
    void shouldValidateTradeExecutedEventInvariants() {
        TradeParticipant maker =
                new TradeParticipant(
                        orderId,
                        userId,
                        OrderSide.SELL,
                        BigDecimal.ZERO,
                        Asset.of("BTC"),
                        OrderStatus.FILLED,
                        new BigDecimal("1.0"),
                        new BigDecimal("60000.00"),
                        null);

        TradeParticipant taker =
                new TradeParticipant(
                        UUID.randomUUID(),
                        UUID.randomUUID(),
                        OrderSide.BUY,
                        BigDecimal.ZERO,
                        Asset.of("USDT"),
                        OrderStatus.FILLED,
                        new BigDecimal("1.0"),
                        new BigDecimal("60000.00"),
                        null);

        // Required non-null check
        assertThatThrownBy(
                        () ->
                                new TradeExecutedEvent(
                                        null,
                                        now,
                                        "trace-1",
                                        UUID.randomUUID(),
                                        symbol,
                                        new BigDecimal("60000.00"),
                                        new BigDecimal("1.0"),
                                        1L,
                                        maker,
                                        taker))
                .isInstanceOf(NullPointerException.class)
                .hasMessageContaining("eventId must not be null");

        // Positive price check
        assertThatThrownBy(
                        () ->
                                new TradeExecutedEvent(
                                        eventId,
                                        now,
                                        "trace-1",
                                        UUID.randomUUID(),
                                        symbol,
                                        BigDecimal.ZERO,
                                        new BigDecimal("1.0"),
                                        1L,
                                        maker,
                                        taker))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("price must be strictly positive");

        // Positive quantity check
        assertThatThrownBy(
                        () ->
                                new TradeExecutedEvent(
                                        eventId,
                                        now,
                                        "trace-1",
                                        UUID.randomUUID(),
                                        symbol,
                                        new BigDecimal("60000.00"),
                                        new BigDecimal("-0.5"),
                                        1L,
                                        maker,
                                        taker))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("quantity must be strictly positive");

        // Non-negative sequence
        assertThatThrownBy(
                        () ->
                                new TradeExecutedEvent(
                                        eventId,
                                        now,
                                        "trace-1",
                                        UUID.randomUUID(),
                                        symbol,
                                        new BigDecimal("60000.00"),
                                        new BigDecimal("1.0"),
                                        -1L,
                                        maker,
                                        taker))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("tradeSequence must not be negative");
    }

    @Test
    @DisplayName("OrderAcceptedEvent validates required fields and optional field ranges")
    void shouldValidateOrderAcceptedEventInvariants() {
        // Required null checks
        assertThatThrownBy(
                        () ->
                                new OrderAcceptedEvent(
                                        null,
                                        now,
                                        null,
                                        orderId,
                                        userId,
                                        null,
                                        symbol,
                                        OrderSide.BUY,
                                        OrderType.LIMIT,
                                        new BigDecimal("60000.00"),
                                        new BigDecimal("1.0"),
                                        TimeInForce.GTC,
                                        null,
                                        OrderStatus.NEW))
                .isInstanceOf(NullPointerException.class)
                .hasMessageContaining("eventId must not be null");

        // Non-positive quantity
        assertThatThrownBy(
                        () ->
                                new OrderAcceptedEvent(
                                        eventId,
                                        now,
                                        null,
                                        orderId,
                                        userId,
                                        null,
                                        symbol,
                                        OrderSide.BUY,
                                        OrderType.LIMIT,
                                        new BigDecimal("60000.00"),
                                        BigDecimal.ZERO,
                                        TimeInForce.GTC,
                                        null,
                                        OrderStatus.NEW))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("quantity must be strictly positive");

        // Non-positive price when specified
        assertThatThrownBy(
                        () ->
                                new OrderAcceptedEvent(
                                        eventId,
                                        now,
                                        null,
                                        orderId,
                                        userId,
                                        null,
                                        symbol,
                                        OrderSide.BUY,
                                        OrderType.LIMIT,
                                        new BigDecimal("-100.00"),
                                        new BigDecimal("1.0"),
                                        TimeInForce.GTC,
                                        null,
                                        OrderStatus.NEW))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("price must be strictly positive when specified");

        // Non-positive stopPrice when specified
        assertThatThrownBy(
                        () ->
                                new OrderAcceptedEvent(
                                        eventId,
                                        now,
                                        null,
                                        orderId,
                                        userId,
                                        null,
                                        symbol,
                                        OrderSide.BUY,
                                        OrderType.STOP_LIMIT,
                                        new BigDecimal("60000.00"),
                                        new BigDecimal("1.0"),
                                        TimeInForce.GTC,
                                        BigDecimal.ZERO,
                                        OrderStatus.NEW))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("stopPrice must be strictly positive when specified");

        // Valid MARKET order with null price and stopPrice
        OrderAcceptedEvent marketOrder =
                new OrderAcceptedEvent(
                        eventId,
                        now,
                        null,
                        orderId,
                        userId,
                        null,
                        symbol,
                        OrderSide.BUY,
                        OrderType.MARKET,
                        null,
                        new BigDecimal("1.0"),
                        TimeInForce.IOC,
                        null,
                        OrderStatus.NEW);
        assertThat(marketOrder.price()).isNull();
        assertThat(marketOrder.stopPrice()).isNull();
    }

    @Test
    @DisplayName("OrderCancelledEvent validates non-null required fields and non-negative amounts")
    void shouldValidateOrderCancelledEventInvariants() {
        assertThatThrownBy(
                        () ->
                                new OrderCancelledEvent(
                                        eventId,
                                        now,
                                        null,
                                        orderId,
                                        userId,
                                        symbol,
                                        OrderSide.BUY,
                                        new BigDecimal("60000.00"),
                                        new BigDecimal("-0.1"),
                                        null,
                                        CancellationReason.USER_REQUESTED))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("remainingQuantity must not be negative");

        assertThatThrownBy(
                        () ->
                                new OrderCancelledEvent(
                                        eventId,
                                        now,
                                        null,
                                        orderId,
                                        userId,
                                        symbol,
                                        OrderSide.BUY,
                                        new BigDecimal("60000.00"),
                                        new BigDecimal("1.0"),
                                        new BigDecimal("-50.00"),
                                        CancellationReason.USER_REQUESTED))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("quoteAmount must not be negative when specified");

        // Valid with remainingQuantity = ZERO and null optional fields
        OrderCancelledEvent event =
                new OrderCancelledEvent(
                        eventId,
                        now,
                        null,
                        orderId,
                        userId,
                        symbol,
                        OrderSide.SELL,
                        null,
                        BigDecimal.ZERO,
                        null,
                        CancellationReason.USER_REQUESTED);
        assertThat(event.remainingQuantity()).isEqualTo(BigDecimal.ZERO);
    }

    @Test
    @DisplayName("OrderExpiredEvent validates non-null required fields and bounds")
    void shouldValidateOrderExpiredEventInvariants() {
        assertThatThrownBy(
                        () ->
                                new OrderExpiredEvent(
                                        eventId,
                                        now,
                                        null,
                                        orderId,
                                        userId,
                                        symbol,
                                        OrderSide.BUY,
                                        new BigDecimal("-1.00"),
                                        new BigDecimal("1.0"),
                                        null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("price must be strictly positive when specified");

        assertThatThrownBy(
                        () ->
                                new OrderExpiredEvent(
                                        eventId,
                                        now,
                                        null,
                                        orderId,
                                        userId,
                                        symbol,
                                        OrderSide.BUY,
                                        new BigDecimal("60000.00"),
                                        new BigDecimal("-0.01"),
                                        null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("remainingQuantity must not be negative");
    }

    @Test
    @DisplayName("OrderRejectedEvent validates non-null required fields and bounds")
    void shouldValidateOrderRejectedEventInvariants() {
        assertThatThrownBy(
                        () ->
                                new OrderRejectedEvent(
                                        eventId,
                                        now,
                                        null,
                                        orderId,
                                        userId,
                                        symbol,
                                        OrderSide.BUY,
                                        new BigDecimal("60000.00"),
                                        new BigDecimal("1.0"),
                                        null,
                                        null,
                                        "Message"))
                .isInstanceOf(NullPointerException.class)
                .hasMessageContaining("reasonCode must not be null");

        OrderRejectedEvent event =
                new OrderRejectedEvent(
                        eventId,
                        now,
                        null,
                        orderId,
                        userId,
                        symbol,
                        OrderSide.BUY,
                        null,
                        BigDecimal.ZERO,
                        null,
                        ErrorCode.CIRCUIT_BREAKER_TRIGGERED,
                        null);
        assertThat(event.reasonCode()).isEqualTo(ErrorCode.CIRCUIT_BREAKER_TRIGGERED);
        assertThat(event.reasonMessage()).isNull();
    }

    @Test
    @DisplayName(
            "OrderTriggeredEvent validates non-null required fields and strictly positive prices")
    void shouldValidateOrderTriggeredEventInvariants() {
        assertThatThrownBy(
                        () ->
                                new OrderTriggeredEvent(
                                        eventId,
                                        now,
                                        null,
                                        orderId,
                                        userId,
                                        null,
                                        symbol,
                                        OrderSide.BUY,
                                        BigDecimal.ZERO,
                                        new BigDecimal("1.0"),
                                        TimeInForce.GTC,
                                        new BigDecimal("59000.00"),
                                        OrderStatus.TRIGGERED))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("price must be strictly positive");

        assertThatThrownBy(
                        () ->
                                new OrderTriggeredEvent(
                                        eventId,
                                        now,
                                        null,
                                        orderId,
                                        userId,
                                        null,
                                        symbol,
                                        OrderSide.BUY,
                                        new BigDecimal("60000.00"),
                                        new BigDecimal("1.0"),
                                        TimeInForce.GTC,
                                        BigDecimal.ZERO,
                                        OrderStatus.TRIGGERED))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("stopPrice must be strictly positive");
    }

    @Test
    @DisplayName("CandleUpdateEvent validates price positivity and temporal ordering")
    void shouldValidateCandleUpdateEventInvariants() {
        Instant openTime = Instant.parse("2026-10-10T10:00:00Z");
        Instant closeTime = Instant.parse("2026-10-10T10:01:00Z");

        // Non-positive price
        assertThatThrownBy(
                        () ->
                                new CandleUpdateEvent(
                                        eventId,
                                        now,
                                        null,
                                        symbol,
                                        CandleInterval.ONE_MINUTE,
                                        openTime,
                                        closeTime,
                                        BigDecimal.ZERO,
                                        new BigDecimal("60100.00"),
                                        new BigDecimal("59900.00"),
                                        new BigDecimal("60050.00"),
                                        new BigDecimal("10.5"),
                                        false))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Candlestick prices must be strictly positive");

        // Negative volume
        assertThatThrownBy(
                        () ->
                                new CandleUpdateEvent(
                                        eventId,
                                        now,
                                        null,
                                        symbol,
                                        CandleInterval.ONE_MINUTE,
                                        openTime,
                                        closeTime,
                                        new BigDecimal("60000.00"),
                                        new BigDecimal("60100.00"),
                                        new BigDecimal("59900.00"),
                                        new BigDecimal("60050.00"),
                                        new BigDecimal("-1.0"),
                                        false))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("volume must not be negative");

        // Inverted time ordering: closeTime is before openTime
        assertThatThrownBy(
                        () ->
                                new CandleUpdateEvent(
                                        eventId,
                                        now,
                                        null,
                                        symbol,
                                        CandleInterval.ONE_MINUTE,
                                        closeTime,
                                        openTime,
                                        new BigDecimal("60000.00"),
                                        new BigDecimal("60100.00"),
                                        new BigDecimal("59900.00"),
                                        new BigDecimal("60050.00"),
                                        new BigDecimal("10.0"),
                                        false))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("closeTime must be strictly after openTime");
    }

    @Test
    @DisplayName("TickerUpdateEvent validates price positivity and volume non-negativity")
    void shouldValidateTickerUpdateEventInvariants() {
        // Non-positive lastPrice
        assertThatThrownBy(
                        () ->
                                new TickerUpdateEvent(
                                        eventId,
                                        now,
                                        null,
                                        symbol,
                                        BigDecimal.ZERO,
                                        new BigDecimal("100.00"),
                                        new BigDecimal("0.5"),
                                        new BigDecimal("61000.00"),
                                        new BigDecimal("59000.00"),
                                        new BigDecimal("1000.0"),
                                        new BigDecimal("60000000.0")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Ticker prices must be strictly positive");

        // Negative volume
        assertThatThrownBy(
                        () ->
                                new TickerUpdateEvent(
                                        eventId,
                                        now,
                                        null,
                                        symbol,
                                        new BigDecimal("60000.00"),
                                        new BigDecimal("100.00"),
                                        new BigDecimal("0.5"),
                                        new BigDecimal("61000.00"),
                                        new BigDecimal("59000.00"),
                                        new BigDecimal("-1.0"),
                                        new BigDecimal("60000000.0")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("volume must not be negative");

        // Negative quote volume
        assertThatThrownBy(
                        () ->
                                new TickerUpdateEvent(
                                        eventId,
                                        now,
                                        null,
                                        symbol,
                                        new BigDecimal("60000.00"),
                                        new BigDecimal("100.00"),
                                        new BigDecimal("0.5"),
                                        new BigDecimal("61000.00"),
                                        new BigDecimal("59000.00"),
                                        new BigDecimal("10.0"),
                                        new BigDecimal("-5.0")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("quoteVolume must not be negative");

        // Non-positive highPrice
        assertThatThrownBy(
                        () ->
                                new TickerUpdateEvent(
                                        eventId,
                                        now,
                                        null,
                                        symbol,
                                        new BigDecimal("60000.00"),
                                        new BigDecimal("100.00"),
                                        new BigDecimal("0.5"),
                                        BigDecimal.ZERO,
                                        new BigDecimal("59000.00"),
                                        new BigDecimal("10.0"),
                                        new BigDecimal("100.0")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Ticker prices must be strictly positive");

        // Non-positive lowPrice
        assertThatThrownBy(
                        () ->
                                new TickerUpdateEvent(
                                        eventId,
                                        now,
                                        null,
                                        symbol,
                                        new BigDecimal("60000.00"),
                                        new BigDecimal("100.00"),
                                        new BigDecimal("0.5"),
                                        new BigDecimal("61000.00"),
                                        BigDecimal.ZERO,
                                        new BigDecimal("10.0"),
                                        new BigDecimal("100.0")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Ticker prices must be strictly positive");
    }

    @Test
    @DisplayName("CandleUpdateEvent validates high, low, and close price positivity")
    void shouldValidateCandleUpdateEventPriceBounds() {
        Instant openTime = Instant.parse("2026-10-10T10:00:00Z");
        Instant closeTime = Instant.parse("2026-10-10T10:01:00Z");

        assertThatThrownBy(
                        () ->
                                new CandleUpdateEvent(
                                        eventId,
                                        now,
                                        null,
                                        symbol,
                                        CandleInterval.ONE_MINUTE,
                                        openTime,
                                        closeTime,
                                        new BigDecimal("60000.00"),
                                        BigDecimal.ZERO,
                                        new BigDecimal("59900.00"),
                                        new BigDecimal("60050.00"),
                                        BigDecimal.ONE,
                                        false))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Candlestick prices must be strictly positive");

        assertThatThrownBy(
                        () ->
                                new CandleUpdateEvent(
                                        eventId,
                                        now,
                                        null,
                                        symbol,
                                        CandleInterval.ONE_MINUTE,
                                        openTime,
                                        closeTime,
                                        new BigDecimal("60000.00"),
                                        new BigDecimal("60100.00"),
                                        BigDecimal.ZERO,
                                        new BigDecimal("60050.00"),
                                        BigDecimal.ONE,
                                        false))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Candlestick prices must be strictly positive");

        assertThatThrownBy(
                        () ->
                                new CandleUpdateEvent(
                                        eventId,
                                        now,
                                        null,
                                        symbol,
                                        CandleInterval.ONE_MINUTE,
                                        openTime,
                                        closeTime,
                                        new BigDecimal("60000.00"),
                                        new BigDecimal("60100.00"),
                                        new BigDecimal("59900.00"),
                                        BigDecimal.ZERO,
                                        BigDecimal.ONE,
                                        false))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Candlestick prices must be strictly positive");
    }

    @Test
    @DisplayName("TradeExecutedEvent resolves buyer and seller when maker is buyer")
    void shouldResolveBuyerAndSellerWhenMakerIsBuyer() {
        TradeParticipant makerBuyer =
                new TradeParticipant(
                        orderId,
                        userId,
                        OrderSide.BUY,
                        BigDecimal.ZERO,
                        Asset.of("BTC"),
                        OrderStatus.FILLED,
                        new BigDecimal("1.0"),
                        new BigDecimal("60000.00"),
                        null);

        TradeParticipant takerSeller =
                new TradeParticipant(
                        UUID.randomUUID(),
                        UUID.randomUUID(),
                        OrderSide.SELL,
                        BigDecimal.ZERO,
                        Asset.of("USDT"),
                        OrderStatus.FILLED,
                        new BigDecimal("1.0"),
                        new BigDecimal("60000.00"),
                        null);

        TradeExecutedEvent trade =
                new TradeExecutedEvent(
                        eventId,
                        now,
                        "trace-1",
                        UUID.randomUUID(),
                        symbol,
                        new BigDecimal("60000.00"),
                        new BigDecimal("1.0"),
                        1L,
                        makerBuyer,
                        takerSeller);

        assertThat(trade.buyer()).isSameAs(makerBuyer);
        assertThat(trade.seller()).isSameAs(takerSeller);
    }

    @Test
    @DisplayName("Events allow non-null valid optional prices and quote amounts")
    void shouldAcceptValidOptionalPricesAndQuoteAmounts() {
        OrderAcceptedEvent accepted =
                new OrderAcceptedEvent(
                        eventId,
                        now,
                        "trace",
                        orderId,
                        userId,
                        "client-1",
                        symbol,
                        OrderSide.BUY,
                        OrderType.STOP_LIMIT,
                        new BigDecimal("60000.00"),
                        new BigDecimal("1.5"),
                        TimeInForce.GTC,
                        new BigDecimal("59000.00"),
                        OrderStatus.NEW);
        assertThat(accepted.price()).isEqualTo(new BigDecimal("60000.00"));
        assertThat(accepted.stopPrice()).isEqualTo(new BigDecimal("59000.00"));

        OrderCancelledEvent cancelled =
                new OrderCancelledEvent(
                        eventId,
                        now,
                        "trace",
                        orderId,
                        userId,
                        symbol,
                        OrderSide.BUY,
                        new BigDecimal("60000.00"),
                        new BigDecimal("1.0"),
                        new BigDecimal("60000.00"),
                        CancellationReason.USER_REQUESTED);
        assertThat(cancelled.price()).isEqualTo(new BigDecimal("60000.00"));
        assertThat(cancelled.quoteAmount()).isEqualTo(new BigDecimal("60000.00"));

        OrderExpiredEvent expired =
                new OrderExpiredEvent(
                        eventId,
                        now,
                        "trace",
                        orderId,
                        userId,
                        symbol,
                        OrderSide.BUY,
                        new BigDecimal("60000.00"),
                        new BigDecimal("1.0"),
                        new BigDecimal("60000.00"));
        assertThat(expired.price()).isEqualTo(new BigDecimal("60000.00"));
        assertThat(expired.quoteAmount()).isEqualTo(new BigDecimal("60000.00"));

        OrderRejectedEvent rejected =
                new OrderRejectedEvent(
                        eventId,
                        now,
                        "trace",
                        orderId,
                        userId,
                        symbol,
                        OrderSide.BUY,
                        new BigDecimal("60000.00"),
                        new BigDecimal("1.0"),
                        new BigDecimal("60000.00"),
                        ErrorCode.CIRCUIT_BREAKER_TRIGGERED,
                        "Price breach");
        assertThat(rejected.price()).isEqualTo(new BigDecimal("60000.00"));
        assertThat(rejected.quoteAmount()).isEqualTo(new BigDecimal("60000.00"));

        // Rejection tests for negative prices on cancel, expired, rejected
        assertThatThrownBy(
                        () ->
                                new OrderCancelledEvent(
                                        eventId,
                                        now,
                                        null,
                                        orderId,
                                        userId,
                                        symbol,
                                        OrderSide.BUY,
                                        new BigDecimal("-10.0"),
                                        BigDecimal.ONE,
                                        null,
                                        CancellationReason.USER_REQUESTED))
                .isInstanceOf(IllegalArgumentException.class);

        assertThatThrownBy(
                        () ->
                                new OrderExpiredEvent(
                                        eventId,
                                        now,
                                        null,
                                        orderId,
                                        userId,
                                        symbol,
                                        OrderSide.BUY,
                                        new BigDecimal("60000.0"),
                                        BigDecimal.ONE,
                                        new BigDecimal("-1.0")))
                .isInstanceOf(IllegalArgumentException.class);

        assertThatThrownBy(
                        () ->
                                new OrderRejectedEvent(
                                        eventId,
                                        now,
                                        null,
                                        orderId,
                                        userId,
                                        symbol,
                                        OrderSide.BUY,
                                        new BigDecimal("-10.0"),
                                        BigDecimal.ONE,
                                        null,
                                        ErrorCode.CIRCUIT_BREAKER_TRIGGERED,
                                        null))
                .isInstanceOf(IllegalArgumentException.class);

        assertThatThrownBy(
                        () ->
                                new OrderRejectedEvent(
                                        eventId,
                                        now,
                                        null,
                                        orderId,
                                        userId,
                                        symbol,
                                        OrderSide.BUY,
                                        new BigDecimal("60000.0"),
                                        BigDecimal.ONE,
                                        new BigDecimal("-1.0"),
                                        ErrorCode.CIRCUIT_BREAKER_TRIGGERED,
                                        null))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
