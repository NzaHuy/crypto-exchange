package com.cryptoexchange.gateway.websocket.broadcast;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.cryptoexchange.common.enums.BalanceUpdateReason;
import com.cryptoexchange.common.enums.CancellationReason;
import com.cryptoexchange.common.enums.CandleInterval;
import com.cryptoexchange.common.enums.ErrorCode;
import com.cryptoexchange.common.enums.OrderSide;
import com.cryptoexchange.common.enums.OrderStatus;
import com.cryptoexchange.common.enums.OrderType;
import com.cryptoexchange.common.enums.TimeInForce;
import com.cryptoexchange.common.event.BalanceUpdatedEvent;
import com.cryptoexchange.common.event.CandleUpdateEvent;
import com.cryptoexchange.common.event.DepthUpdateEvent;
import com.cryptoexchange.common.event.DomainEvent;
import com.cryptoexchange.common.event.OrderAcceptedEvent;
import com.cryptoexchange.common.event.OrderCancelledEvent;
import com.cryptoexchange.common.event.OrderExpiredEvent;
import com.cryptoexchange.common.event.OrderRejectedEvent;
import com.cryptoexchange.common.event.OrderTriggeredEvent;
import com.cryptoexchange.common.event.TickerUpdateEvent;
import com.cryptoexchange.common.event.TradeExecutedEvent;
import com.cryptoexchange.common.event.TradeParticipant;
import com.cryptoexchange.common.model.Symbol;
import com.cryptoexchange.gateway.websocket.model.BinanceTickerPayload;
import com.cryptoexchange.gateway.websocket.model.BinanceTradePayload;
import com.cryptoexchange.gateway.websocket.model.PrivateBalancePayload;
import com.cryptoexchange.gateway.websocket.model.PrivateOrderPayload;
import com.cryptoexchange.gateway.websocket.registry.WebSocketSubscriptionRegistry;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

class WebSocketBroadcastConsumerTest {

    private WebSocketSubscriptionRegistry subscriptionRegistry;
    private ObjectMapper objectMapper;
    private WebSocketBroadcastConsumer consumer;

    @BeforeEach
    void setUp() {
        subscriptionRegistry = mock(WebSocketSubscriptionRegistry.class);
        objectMapper = new ObjectMapper();
        objectMapper.registerModule(new JavaTimeModule());
        consumer = new WebSocketBroadcastConsumer(subscriptionRegistry, objectMapper);
    }

    @Test
    @DisplayName("Constructor should enforce non-null parameters")
    void constructor_shouldRejectNulls() {
        assertThatThrownBy(() -> new WebSocketBroadcastConsumer(null, objectMapper))
                .isInstanceOf(NullPointerException.class)
                .hasMessageContaining("subscriptionRegistry must not be null");

        assertThatThrownBy(() -> new WebSocketBroadcastConsumer(subscriptionRegistry, null))
                .isInstanceOf(NullPointerException.class)
                .hasMessageContaining("objectMapper must not be null");
    }

    @Test
    @DisplayName("consumeTrade should ignore null or blank payloads")
    void consumeTrade_shouldIgnoreBlankPayloads() {
        consumer.consumeTrade(null);
        consumer.consumeTrade("");
        consumer.consumeTrade("   ");

        verify(subscriptionRegistry, never()).broadcast(any(), any());
    }

    @Test
    @DisplayName("consumeTrade should skip broadcast when stream has no subscribers")
    void consumeTrade_noSubscribers_shouldSkipBroadcast() throws Exception {
        TradeExecutedEvent event = createTradeEvent("BTC_USDT", 100L);
        String json = serializeDomainEvent(event);

        when(subscriptionRegistry.hasSubscribers("btcusdt@trade")).thenReturn(false);
        when(subscriptionRegistry.hasSubscribers("btc_usdt@trade")).thenReturn(false);

        consumer.consumeTrade(json);

        verify(subscriptionRegistry).hasSubscribers("btcusdt@trade");
        verify(subscriptionRegistry).hasSubscribers("btc_usdt@trade");
        verify(subscriptionRegistry, never()).broadcast(any(), any());
    }

    @Test
    @DisplayName("consumeTrade should broadcast to both Binance and canonical stream subscribers")
    void consumeTrade_withSubscribers_shouldBroadcast() throws Exception {
        TradeExecutedEvent event = createTradeEvent("BTC_USDT", 100L);
        String json = serializeDomainEvent(event);

        when(subscriptionRegistry.hasSubscribers("btcusdt@trade")).thenReturn(true);
        when(subscriptionRegistry.hasSubscribers("btc_usdt@trade")).thenReturn(true);

        consumer.consumeTrade(json);

        verify(subscriptionRegistry).broadcast(eq("btcusdt@trade"), any(BinanceTradePayload.class));
        verify(subscriptionRegistry)
                .broadcast(eq("btc_usdt@trade"), any(BinanceTradePayload.class));
        verify(subscriptionRegistry)
                .broadcastUser(
                        eq(event.maker().userId().toString()),
                        eq("account@order"),
                        any(PrivateOrderPayload.class));
        verify(subscriptionRegistry)
                .broadcastUser(
                        eq(event.taker().userId().toString()),
                        eq("account@order"),
                        any(PrivateOrderPayload.class));
    }

    @Test
    @DisplayName("consumeOrderEvent should route all order lifecycle events to owning user only")
    void consumeOrderEvent_shouldRouteOrderLifecycleToOwner() throws Exception {
        for (DomainEvent event : orderLifecycleEvents().toList()) {
            String json = serializeDomainEvent(event);
            consumer.consumeOrderEvent(json);
        }

        verify(subscriptionRegistry, times(5))
                .broadcastUser(
                        any(String.class), eq("account@order"), any(PrivateOrderPayload.class));
        verify(subscriptionRegistry, never()).broadcast(any(), any());
    }

    @Test
    @DisplayName("consumeOrderEvent should ignore non-order events and malformed payloads")
    void consumeOrderEvent_shouldIgnoreUnexpectedAndMalformed() throws Exception {
        consumer.consumeOrderEvent(null);
        consumer.consumeOrderEvent("   ");
        consumer.consumeOrderEvent("{bad json");
        consumer.consumeOrderEvent(serializeDomainEvent(createTradeEvent("BTC_USDT", 1L)));
        consumer.consumeOrderEvent(serializeDomainEvent(createTickerEvent("BTC_USDT")));

        verify(subscriptionRegistry, never()).broadcastUser(any(), any(), any());
    }

    @Test
    @DisplayName("consumeBalanceEvent should route BalanceUpdatedEvent to owning user only")
    void consumeBalanceEvent_shouldRouteToOwner() throws Exception {
        UUID userId = UUID.randomUUID();
        BalanceUpdatedEvent event =
                new BalanceUpdatedEvent(
                        UUID.randomUUID(),
                        Instant.now(),
                        "trace-bal",
                        userId,
                        BalanceUpdateReason.DEPOSIT,
                        "tx-1",
                        List.of(
                                BalanceUpdatedEvent.BalanceSnapshot.of(
                                        "USDT", new BigDecimal("100.00000000"), BigDecimal.ZERO)));

        consumer.consumeBalanceEvent(serializeDomainEvent(event));

        verify(subscriptionRegistry)
                .broadcastUser(
                        eq(userId.toString()),
                        eq("account@balance"),
                        any(PrivateBalancePayload.class));
        verify(subscriptionRegistry, never()).broadcast(any(), any());
    }

    @Test
    @DisplayName("consumeBalanceEvent should ignore non-balance events")
    void consumeBalanceEvent_shouldIgnoreUnexpected() throws Exception {
        consumer.consumeBalanceEvent(serializeDomainEvent(createTickerEvent("BTC_USDT")));

        verify(subscriptionRegistry, never()).broadcastUser(any(), any(), any());
    }

    @ParameterizedTest
    @MethodSource("nonTradeDomainEvents")
    @DisplayName("consumeTrade should safely ignore unexpected DomainEvent types on trading.trades")
    void consumeTrade_unexpectedDomainEvent_shouldIgnore(DomainEvent event) throws Exception {
        consumer.consumeTrade(serializeDomainEvent(event));

        verify(subscriptionRegistry, never()).broadcast(any(), any());
    }

    @Test
    @DisplayName("consumeTrade should catch and handle invalid payload without throwing")
    void consumeTrade_invalidJson_shouldHandleGracefully() {
        consumer.consumeTrade("not-valid-json");

        verify(subscriptionRegistry, never()).broadcast(any(), any());
    }

    @Test
    @DisplayName("consumeMarketDataTick should ignore null or blank payloads")
    void consumeMarketDataTick_shouldIgnoreBlankPayloads() {
        consumer.consumeMarketDataTick(null);
        consumer.consumeMarketDataTick("");
        consumer.consumeMarketDataTick("   ");

        verify(subscriptionRegistry, never()).broadcast(any(), any());
    }

    @Test
    @DisplayName("consumeMarketDataTick should skip broadcast when kline has no subscribers")
    void consumeMarketDataTick_klineWithoutSubscribers_shouldSkipBroadcast() throws Exception {
        consumer.consumeMarketDataTick(serializeDomainEvent(createCandleEvent()));

        verify(subscriptionRegistry).hasSubscribers("btcusdt@kline_1m");
        verify(subscriptionRegistry).hasSubscribers("btc_usdt@kline_1m");
        verify(subscriptionRegistry, never()).broadcast(any(), any());
    }

    @ParameterizedTest
    @MethodSource("unexpectedMarketDataDomainEvents")
    @DisplayName(
            "consumeMarketDataTick should safely ignore unexpected DomainEvent types on"
                    + " marketdata.ticks")
    void consumeMarketDataTick_unexpectedDomainEvent_shouldIgnore(DomainEvent event)
            throws Exception {
        consumer.consumeMarketDataTick(serializeDomainEvent(event));

        verify(subscriptionRegistry, never()).broadcast(any(), any());
    }

    @Test
    @DisplayName("consumeMarketDataTick should skip broadcast when ticker has no subscribers")
    void consumeMarketDataTick_noSubscribers_shouldSkipBroadcast() throws Exception {
        TickerUpdateEvent event = createTickerEvent("ETH_USDT");
        String json = serializeDomainEvent(event);

        when(subscriptionRegistry.hasSubscribers("ethusdt@ticker")).thenReturn(false);
        when(subscriptionRegistry.hasSubscribers("eth_usdt@ticker")).thenReturn(false);

        consumer.consumeMarketDataTick(json);

        verify(subscriptionRegistry).hasSubscribers("ethusdt@ticker");
        verify(subscriptionRegistry).hasSubscribers("eth_usdt@ticker");
        verify(subscriptionRegistry, never()).broadcast(any(), any());
    }

    @Test
    @DisplayName("consumeMarketDataTick should broadcast to subscribers when stream is active")
    void consumeMarketDataTick_withSubscribers_shouldBroadcast() throws Exception {
        TickerUpdateEvent event = createTickerEvent("ETH_USDT");
        String json = serializeDomainEvent(event);

        when(subscriptionRegistry.hasSubscribers("ethusdt@ticker")).thenReturn(false);
        when(subscriptionRegistry.hasSubscribers("eth_usdt@ticker")).thenReturn(true);

        consumer.consumeMarketDataTick(json);

        verify(subscriptionRegistry, never()).broadcast(eq("ethusdt@ticker"), any());
        verify(subscriptionRegistry)
                .broadcast(eq("eth_usdt@ticker"), any(BinanceTickerPayload.class));
    }

    @Test
    @DisplayName("consumeMarketDataTick should catch and handle invalid payload without throwing")
    void consumeMarketDataTick_invalidJson_shouldHandleGracefully() {
        consumer.consumeMarketDataTick("{broken-json");

        verify(subscriptionRegistry, never()).broadcast(any(), any());
    }

    static Stream<DomainEvent> nonTradeDomainEvents() {
        return Stream.concat(
                Stream.of(
                        createTickerEvent("BTC_USDT"),
                        createCandleEvent(),
                        new DepthUpdateEvent(
                                UUID.randomUUID(),
                                Instant.now(),
                                null,
                                Symbol.of("BTC_USDT"),
                                1L,
                                List.of(),
                                List.of())),
                orderLifecycleEvents());
    }

    static Stream<DomainEvent> unexpectedMarketDataDomainEvents() {
        return Stream.concat(Stream.of(createTradeEvent("BTC_USDT", 1L)), orderLifecycleEvents());
    }

    private static Stream<DomainEvent> orderLifecycleEvents() {
        Instant now = Instant.now();
        UUID orderId = UUID.randomUUID();
        UUID userId = UUID.randomUUID();
        return Stream.of(
                new OrderAcceptedEvent(
                        UUID.randomUUID(),
                        now,
                        "trace-acc",
                        orderId,
                        userId,
                        null,
                        "BTC_USDT",
                        OrderSide.BUY,
                        OrderType.LIMIT,
                        new BigDecimal("60000.00"),
                        new BigDecimal("0.5"),
                        TimeInForce.GTC,
                        null),
                new OrderCancelledEvent(
                        UUID.randomUUID(),
                        now,
                        "trace-can",
                        orderId,
                        userId,
                        "BTC_USDT",
                        OrderSide.BUY,
                        new BigDecimal("60000.00"),
                        new BigDecimal("0.5"),
                        new BigDecimal("30000.00"),
                        CancellationReason.USER_REQUESTED),
                new OrderRejectedEvent(
                        UUID.randomUUID(),
                        now,
                        "trace-rej",
                        orderId,
                        userId,
                        "BTC_USDT",
                        OrderSide.BUY,
                        new BigDecimal("60000.00"),
                        new BigDecimal("0.5"),
                        new BigDecimal("30000.00"),
                        ErrorCode.INSUFFICIENT_BALANCE,
                        "Insufficient funds"),
                new OrderExpiredEvent(
                        UUID.randomUUID(),
                        now,
                        "trace-exp",
                        orderId,
                        userId,
                        "BTC_USDT",
                        OrderSide.BUY,
                        new BigDecimal("60000.00"),
                        new BigDecimal("0.5"),
                        new BigDecimal("30000.00")),
                new OrderTriggeredEvent(
                        UUID.randomUUID(),
                        now,
                        "trace-trg",
                        orderId,
                        userId,
                        "BTC_USDT",
                        OrderSide.BUY,
                        new BigDecimal("60000.00"),
                        new BigDecimal("0.5"),
                        new BigDecimal("59500.00")));
    }

    private String serializeDomainEvent(DomainEvent event) throws Exception {
        return objectMapper.writeValueAsString(event);
    }

    private static TradeExecutedEvent createTradeEvent(String symbol, long seq) {
        Instant now = Instant.now();
        TradeParticipant maker =
                new TradeParticipant(
                        UUID.randomUUID(),
                        UUID.randomUUID(),
                        OrderSide.BUY,
                        BigDecimal.ZERO,
                        "USDT",
                        OrderStatus.FILLED,
                        new BigDecimal("0.5"),
                        new BigDecimal("60000.00"),
                        BigDecimal.ZERO);
        TradeParticipant taker =
                new TradeParticipant(
                        UUID.randomUUID(),
                        UUID.randomUUID(),
                        OrderSide.SELL,
                        BigDecimal.ZERO,
                        "USDT",
                        OrderStatus.FILLED,
                        new BigDecimal("0.5"),
                        new BigDecimal("60000.00"),
                        BigDecimal.ZERO);
        return new TradeExecutedEvent(
                UUID.randomUUID(),
                now,
                "trace-1",
                UUID.randomUUID(),
                symbol,
                new BigDecimal("60000.00"),
                new BigDecimal("0.5"),
                seq,
                maker,
                taker);
    }

    private static TickerUpdateEvent createTickerEvent(String symbol) {
        return new TickerUpdateEvent(
                UUID.randomUUID(),
                Instant.now(),
                "trace-2",
                symbol,
                new BigDecimal("3500.00"),
                new BigDecimal("50.00"),
                new BigDecimal("1.45"),
                new BigDecimal("3550.00"),
                new BigDecimal("3400.00"),
                new BigDecimal("1000.0"),
                new BigDecimal("3500000.0"));
    }

    private static CandleUpdateEvent createCandleEvent() {
        return new CandleUpdateEvent(
                UUID.randomUUID(),
                Instant.now(),
                "trace-candle",
                "BTC_USDT",
                CandleInterval.ONE_MINUTE,
                Instant.now().minusSeconds(60),
                Instant.now(),
                new BigDecimal("65000.00"),
                new BigDecimal("65500.00"),
                new BigDecimal("64800.00"),
                new BigDecimal("65200.00"),
                new BigDecimal("10.5"),
                false);
    }
}
