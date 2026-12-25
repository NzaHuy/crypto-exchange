package com.cryptoexchange.common.event;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.cryptoexchange.common.command.CancelOrderCommand;
import com.cryptoexchange.common.command.OrderCommand;
import com.cryptoexchange.common.command.PlaceOrderCommand;
import com.cryptoexchange.common.enums.BalanceUpdateReason;
import com.cryptoexchange.common.enums.CancellationReason;
import com.cryptoexchange.common.enums.CandleInterval;
import com.cryptoexchange.common.enums.ErrorCode;
import com.cryptoexchange.common.enums.OrderSide;
import com.cryptoexchange.common.enums.OrderStatus;
import com.cryptoexchange.common.enums.OrderType;
import com.cryptoexchange.common.enums.TimeInForce;
import com.cryptoexchange.common.model.Symbol;
import com.fasterxml.jackson.core.JsonParseException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.exc.InvalidTypeIdException;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class EventSerializationTest {

    private ObjectMapper objectMapper;

    @BeforeEach
    void setUp() {
        objectMapper = new ObjectMapper();
        objectMapper.registerModule(new JavaTimeModule());
        objectMapper.disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
    }

    @Test
    @DisplayName(
            "TradeExecutedEvent serializes prices and quantities as strings without floating point loss")
    void shouldSerializeTradeExecutedEventWithPricesAndQuantitiesAsStrings() throws Exception {
        UUID eventId = UUID.randomUUID();
        UUID tradeId = UUID.randomUUID();
        UUID makerOrderId = UUID.randomUUID();
        UUID makerUserId = UUID.randomUUID();
        UUID takerOrderId = UUID.randomUUID();
        UUID takerUserId = UUID.randomUUID();
        Instant now = Instant.parse("2026-09-22T10:15:30.00Z");

        TradeParticipant maker =
                new TradeParticipant(
                        makerOrderId,
                        makerUserId,
                        OrderSide.SELL,
                        new BigDecimal("0.00010000"),
                        "BTC",
                        OrderStatus.FILLED,
                        new BigDecimal("0.50000000"),
                        new BigDecimal("65000.50000000"),
                        null);

        TradeParticipant taker =
                new TradeParticipant(
                        takerOrderId,
                        takerUserId,
                        OrderSide.BUY,
                        new BigDecimal("32.50000000"),
                        "USDT",
                        OrderStatus.PARTIALLY_FILLED,
                        new BigDecimal("0.50000000"),
                        new BigDecimal("65000.50000000"),
                        BigDecimal.ZERO);

        TradeExecutedEvent event =
                new TradeExecutedEvent(
                        eventId,
                        now,
                        "trace-abc-123",
                        tradeId,
                        "BTC_USDT",
                        new BigDecimal("65000.50000000"),
                        new BigDecimal("0.50000000"),
                        1001L,
                        maker,
                        taker);

        assertThat(event.buyer()).isEqualTo(taker);
        assertThat(event.seller()).isEqualTo(maker);

        String json = objectMapper.writeValueAsString(event);
        JsonNode node = objectMapper.readTree(json);

        assertThat(node.get("price").isTextual()).isTrue();
        assertThat(node.get("price").asText()).isEqualTo("65000.50000000");
        assertThat(node.get("quantity").isTextual()).isTrue();
        assertThat(node.get("quantity").asText()).isEqualTo("0.50000000");
        assertThat(node.get("maker").get("fee").isTextual()).isTrue();
        assertThat(node.get("maker").get("fee").asText()).isEqualTo("0.00010000");
        assertThat(node.get("taker").get("cumulativeFilledQuantity").asText())
                .isEqualTo("0.50000000");

        TradeExecutedEvent deserialized = objectMapper.readValue(json, TradeExecutedEvent.class);
        assertThat(deserialized).isEqualTo(event);
        assertThat(deserialized.buyer().side()).isEqualTo(OrderSide.BUY);
        assertThat(deserialized.seller().side()).isEqualTo(OrderSide.SELL);
    }

    @Test
    @DisplayName("TradeExecutedEvent enforces participant invariants and helper methods")
    void shouldEnforceParticipantInvariants() {
        TradeParticipant makerBuy =
                new TradeParticipant(
                        UUID.randomUUID(),
                        UUID.randomUUID(),
                        OrderSide.BUY,
                        new BigDecimal("0.00010000"),
                        "BTC",
                        OrderStatus.FILLED,
                        new BigDecimal("0.50000000"),
                        new BigDecimal("65000.00"),
                        null);
        TradeParticipant makerBuy2 =
                new TradeParticipant(
                        UUID.randomUUID(),
                        UUID.randomUUID(),
                        OrderSide.BUY,
                        new BigDecimal("0.00010000"),
                        "BTC",
                        OrderStatus.FILLED,
                        new BigDecimal("0.50000000"),
                        new BigDecimal("65000.00"),
                        null);
        TradeParticipant takerSell =
                new TradeParticipant(
                        UUID.randomUUID(),
                        UUID.randomUUID(),
                        OrderSide.SELL,
                        new BigDecimal("32.50000000"),
                        "USDT",
                        OrderStatus.PARTIALLY_FILLED,
                        new BigDecimal("0.50000000"),
                        null,
                        null);

        assertThat(makerBuy.isBuy()).isTrue();
        assertThat(makerBuy.isSell()).isFalse();
        assertThat(takerSell.isBuy()).isFalse();
        assertThat(takerSell.isSell()).isTrue();

        assertThatThrownBy(
                        () ->
                                new TradeExecutedEvent(
                                        UUID.randomUUID(),
                                        Instant.now(),
                                        "trace",
                                        UUID.randomUUID(),
                                        "BTC_USDT",
                                        new BigDecimal("65000.00"),
                                        new BigDecimal("0.50"),
                                        1L,
                                        makerBuy,
                                        makerBuy2))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("opposing order sides");

        assertThatThrownBy(
                        () ->
                                new TradeExecutedEvent(
                                        UUID.randomUUID(),
                                        Instant.now(),
                                        "trace",
                                        UUID.randomUUID(),
                                        "BTC_USDT",
                                        new BigDecimal("65000.00"),
                                        new BigDecimal("0.50"),
                                        1L,
                                        null,
                                        takerSell))
                .isInstanceOf(NullPointerException.class);
    }

    @Test
    @DisplayName("OrderTriggeredEvent serializes zero-lookup payload and preserves status")
    void shouldSerializeOrderTriggeredEvent() throws Exception {
        UUID eventId = UUID.randomUUID();
        UUID orderId = UUID.randomUUID();
        UUID userId = UUID.randomUUID();
        Instant now = Instant.parse("2026-09-22T10:15:30.00Z");

        OrderTriggeredEvent event =
                new OrderTriggeredEvent(
                        eventId,
                        now,
                        "trace-trig",
                        orderId,
                        userId,
                        "BTC_USDT",
                        OrderSide.BUY,
                        new BigDecimal("64500.00000000"),
                        new BigDecimal("1.50000000"),
                        new BigDecimal("64000.00000000"));

        assertThat(event.status()).isEqualTo(OrderStatus.TRIGGERED);
        assertThat(event.side()).isEqualTo(OrderSide.BUY);
        assertThat(event.price()).isEqualTo(new BigDecimal("64500.00000000"));
        assertThat(event.quantity()).isEqualTo(new BigDecimal("1.50000000"));

        String json = objectMapper.writeValueAsString(event);
        JsonNode node = objectMapper.readTree(json);

        assertThat(node.get("stopPrice").asText()).isEqualTo("64000.00000000");
        assertThat(node.get("price").asText()).isEqualTo("64500.00000000");
        assertThat(node.get("quantity").asText()).isEqualTo("1.50000000");
        assertThat(node.get("side").asText()).isEqualTo("BUY");
        assertThat(node.get("timeInForce").asText()).isEqualTo("GTC");
        assertThat(node.get("status").asText()).isEqualTo("TRIGGERED");

        OrderTriggeredEvent deserialized = objectMapper.readValue(json, OrderTriggeredEvent.class);
        assertThat(deserialized).isEqualTo(event);
    }

    @Test
    @DisplayName("OrderAcceptedEvent serializes and deserializes successfully")
    void shouldSerializeAndDeserializeOrderAcceptedEvent() throws Exception {
        UUID eventId = UUID.randomUUID();
        UUID orderId = UUID.randomUUID();
        UUID userId = UUID.randomUUID();
        Instant now = Instant.parse("2026-09-22T10:15:30.00Z");

        OrderAcceptedEvent event =
                new OrderAcceptedEvent(
                        eventId,
                        now,
                        "trace-xyz",
                        orderId,
                        userId,
                        "client-ord-99",
                        "ETH_USDT",
                        OrderSide.BUY,
                        OrderType.LIMIT,
                        new BigDecimal("3500.25000000"),
                        new BigDecimal("2.00000000"),
                        TimeInForce.GTC,
                        null);

        String json = objectMapper.writeValueAsString(event);
        JsonNode node = objectMapper.readTree(json);

        assertThat(node.get("price").asText()).isEqualTo("3500.25000000");
        assertThat(node.get("quantity").asText()).isEqualTo("2.00000000");
        assertThat(node.get("side").asText()).isEqualTo("BUY");
        assertThat(node.get("type").asText()).isEqualTo("LIMIT");
        assertThat(node.get("timeInForce").asText()).isEqualTo("GTC");
        assertThat(node.get("status").asText()).isEqualTo("NEW");

        OrderAcceptedEvent deserialized = objectMapper.readValue(json, OrderAcceptedEvent.class);
        assertThat(deserialized).isEqualTo(event);
        assertThat(deserialized.status()).isEqualTo(OrderStatus.NEW);
    }

    @Test
    @DisplayName("OrderRejectedEvent accepts ErrorCode enum in type-safe constructor")
    void shouldConstructOrderRejectedEventWithErrorCode() throws Exception {
        UUID eventId = UUID.randomUUID();
        UUID orderId = UUID.randomUUID();
        UUID userId = UUID.randomUUID();

        OrderRejectedEvent event =
                new OrderRejectedEvent(
                        eventId,
                        Instant.now(),
                        "trace-rej",
                        orderId,
                        userId,
                        "BTC_USDT",
                        OrderSide.BUY,
                        new BigDecimal("70000.00000000"),
                        new BigDecimal("1.50000000"),
                        new BigDecimal("105000.00000000"),
                        ErrorCode.CIRCUIT_BREAKER_TRIGGERED,
                        "Price deviated by 12%");

        assertThat(event.side()).isEqualTo(OrderSide.BUY);
        assertThat(event.price()).isEqualTo(new BigDecimal("70000.00000000"));
        assertThat(event.remainingQuantity()).isEqualTo(new BigDecimal("1.50000000"));
        assertThat(event.quoteAmount()).isEqualTo(new BigDecimal("105000.00000000"));
        assertThat(event.reasonCode()).isEqualTo(ErrorCode.CIRCUIT_BREAKER_TRIGGERED);
        assertThat(event.reasonMessage()).isEqualTo("Price deviated by 12%");

        String json = objectMapper.writeValueAsString(event);
        JsonNode node = objectMapper.readTree(json);
        assertThat(node.get("reasonCode").asText()).isEqualTo("CIRCUIT_BREAKER_TRIGGERED");
        assertThat(node.get("remainingQuantity").asText()).isEqualTo("1.50000000");
        assertThat(node.get("quoteAmount").asText()).isEqualTo("105000.00000000");

        OrderRejectedEvent deserialized = objectMapper.readValue(json, OrderRejectedEvent.class);
        assertThat(deserialized).isEqualTo(event);
    }

    @Test
    @DisplayName("TickerUpdateEvent and CandleUpdateEvent serialize prices as strings")
    void shouldSerializeMarketDataEvents() throws Exception {
        TickerUpdateEvent ticker =
                new TickerUpdateEvent(
                        UUID.randomUUID(),
                        Instant.now(),
                        "trace-tick",
                        "BTC_USDT",
                        new BigDecimal("65000.50000000"),
                        new BigDecimal("1200.50000000"),
                        new BigDecimal("1.88"),
                        new BigDecimal("66000.00000000"),
                        new BigDecimal("63500.00000000"),
                        new BigDecimal("1540.25000000"),
                        new BigDecimal("100116250.00"));

        String tickerJson = objectMapper.writeValueAsString(ticker);
        JsonNode tickerNode = objectMapper.readTree(tickerJson);
        assertThat(tickerNode.get("lastPrice").isTextual()).isTrue();
        assertThat(tickerNode.get("lastPrice").asText()).isEqualTo("65000.50000000");

        CandleUpdateEvent candle =
                new CandleUpdateEvent(
                        UUID.randomUUID(),
                        Instant.now(),
                        "trace-candle",
                        "BTC_USDT",
                        CandleInterval.ONE_MINUTE,
                        Instant.parse("2026-09-22T10:00:00Z"),
                        Instant.parse("2026-09-22T10:01:00Z"),
                        new BigDecimal("64900.00000000"),
                        new BigDecimal("65100.00000000"),
                        new BigDecimal("64850.00000000"),
                        new BigDecimal("65050.00000000"),
                        new BigDecimal("12.50000000"),
                        true);

        String candleJson = objectMapper.writeValueAsString(candle);
        JsonNode candleNode = objectMapper.readTree(candleJson);
        assertThat(candleNode.get("close").isTextual()).isTrue();
        assertThat(candleNode.get("close").asText()).isEqualTo("65050.00000000");
        assertThat(candleNode.get("interval").asText()).isEqualTo("1m");
        assertThat(candleNode.get("isClosed").asBoolean()).isTrue();

        CandleUpdateEvent deserializedCandle =
                objectMapper.readValue(candleJson, CandleUpdateEvent.class);
        assertThat(deserializedCandle.isClosed()).isTrue();
        assertThat(deserializedCandle.interval()).isEqualTo(CandleInterval.ONE_MINUTE);
    }

    @Test
    @DisplayName("Java 21 pattern matching exhaustively evaluates sealed DomainEvent types")
    void shouldExhaustivelyMatchAllDomainEvents() {
        DomainEvent event =
                new OrderCancelledEvent(
                        UUID.randomUUID(),
                        Instant.now(),
                        "trace-1",
                        UUID.randomUUID(),
                        UUID.randomUUID(),
                        "BTC_USDT",
                        OrderSide.BUY,
                        new BigDecimal("65000.00000000"),
                        new BigDecimal("0.25000000"),
                        new BigDecimal("16250.00000000"),
                        CancellationReason.USER_REQUESTED);

        String eventType =
                switch (event) {
                    case OrderAcceptedEvent ignored -> "ORDER_ACCEPTED";
                    case OrderCancelledEvent ignored -> "ORDER_CANCELLED";
                    case OrderRejectedEvent ignored -> "ORDER_REJECTED";
                    case OrderExpiredEvent ignored -> "ORDER_EXPIRED";
                    case OrderTriggeredEvent ignored -> "ORDER_TRIGGERED";
                    case TradeExecutedEvent ignored -> "TRADE_EXECUTED";
                    case TickerUpdateEvent ignored -> "TICKER_UPDATE";
                    case CandleUpdateEvent ignored -> "CANDLE_UPDATE";
                    case DepthUpdateEvent ignored -> "DEPTH_UPDATE";
                    case BalanceUpdatedEvent ignored -> "BALANCE_UPDATED";
                };

        assertThat(eventType).isEqualTo("ORDER_CANCELLED");
        assertThat(event.eventId()).isNotNull();
        assertThat(event.timestamp()).isNotNull();
        assertThat(event.traceId()).isEqualTo("trace-1");
    }

    @Test
    @DisplayName(
            "BalanceUpdatedEvent serializes snapshots as strings and deserializes polymorphically")
    void shouldSerializeAndDeserializeBalanceUpdatedEvent() throws Exception {
        UUID eventId = UUID.randomUUID();
        UUID userId = UUID.randomUUID();
        Instant now = Instant.parse("2026-12-26T05:00:00Z");
        BalanceUpdatedEvent event =
                new BalanceUpdatedEvent(
                        eventId,
                        now,
                        "trace-bal-1",
                        userId,
                        BalanceUpdateReason.TRADE_SETTLEMENT,
                        "trade-123",
                        List.of(
                                BalanceUpdatedEvent.BalanceSnapshot.of(
                                        "USDT",
                                        new BigDecimal("9500.00000000"),
                                        new BigDecimal("0.00000000")),
                                BalanceUpdatedEvent.BalanceSnapshot.of(
                                        "BTC",
                                        new BigDecimal("0.09990000"),
                                        new BigDecimal("0.00000000"))));

        String json = objectMapper.writeValueAsString(event);
        JsonNode root = objectMapper.readTree(json);
        assertThat(root.get("eventType").asText()).isEqualTo("BALANCE_UPDATED");
        assertThat(root.get("reason").asText()).isEqualTo("TRADE_SETTLEMENT");
        assertThat(root.get("referenceId").asText()).isEqualTo("trade-123");
        assertThat(root.get("balances")).hasSize(2);
        assertThat(root.get("balances").get(0).get("available").isTextual()).isTrue();
        assertThat(root.get("balances").get(0).get("available").asText())
                .isEqualTo("9500.00000000");
        assertThat(root.get("balances").get(0).get("total").asText()).isEqualTo("9500.00000000");

        DomainEvent deserialized = objectMapper.readValue(json, DomainEvent.class);
        assertThat(deserialized).isEqualTo(event);
    }

    @Test
    @DisplayName("BalanceUpdatedEvent rejects empty balances and negative snapshot amounts")
    void shouldRejectInvalidBalanceUpdatedEvent() {
        UUID eventId = UUID.randomUUID();
        UUID userId = UUID.randomUUID();
        Instant now = Instant.now();

        assertThatThrownBy(
                        () ->
                                new BalanceUpdatedEvent(
                                        eventId,
                                        now,
                                        null,
                                        userId,
                                        BalanceUpdateReason.DEPOSIT,
                                        "tx-1",
                                        List.of()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("empty");

        assertThatThrownBy(
                        () ->
                                BalanceUpdatedEvent.BalanceSnapshot.of(
                                        "USDT", new BigDecimal("-0.01"), BigDecimal.ZERO))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("available");
    }

    @Test
    @DisplayName("OrderCancelledEvent and OrderExpiredEvent serialize remainingQuantity as string")
    void shouldSerializeOrderTerminationEventsWithRemainingQuantity() throws Exception {
        UUID eventId = UUID.randomUUID();
        UUID orderId = UUID.randomUUID();
        UUID userId = UUID.randomUUID();
        Instant now = Instant.parse("2026-09-22T10:15:30.00Z");

        OrderCancelledEvent cancelled =
                new OrderCancelledEvent(
                        eventId,
                        now,
                        "trace-cancel",
                        orderId,
                        userId,
                        "BTC_USDT",
                        OrderSide.SELL,
                        new BigDecimal("65000.00000000"),
                        new BigDecimal("0.75000000"),
                        null,
                        CancellationReason.USER_REQUESTED);

        String cancelledJson = objectMapper.writeValueAsString(cancelled);
        JsonNode cancelledNode = objectMapper.readTree(cancelledJson);
        assertThat(cancelledNode.get("remainingQuantity").isTextual()).isTrue();
        assertThat(cancelledNode.get("remainingQuantity").asText()).isEqualTo("0.75000000");
        assertThat(cancelledNode.get("reason").asText()).isEqualTo("USER_REQUESTED");

        OrderCancelledEvent deserializedCancelled =
                objectMapper.readValue(cancelledJson, OrderCancelledEvent.class);
        assertThat(deserializedCancelled.remainingQuantity())
                .isEqualTo(new BigDecimal("0.75000000"));
        assertThat(deserializedCancelled.reason()).isEqualTo(CancellationReason.USER_REQUESTED);

        OrderExpiredEvent expired =
                new OrderExpiredEvent(
                        eventId,
                        now,
                        "trace-expire",
                        orderId,
                        userId,
                        "BTC_USDT",
                        OrderSide.BUY,
                        new BigDecimal("64000.00000000"),
                        new BigDecimal("1.25000000"),
                        new BigDecimal("80000.00000000"));

        String expiredJson = objectMapper.writeValueAsString(expired);
        JsonNode expiredNode = objectMapper.readTree(expiredJson);
        assertThat(expiredNode.get("remainingQuantity").isTextual()).isTrue();
        assertThat(expiredNode.get("remainingQuantity").asText()).isEqualTo("1.25000000");
        assertThat(expiredNode.get("quoteAmount").asText()).isEqualTo("80000.00000000");

        OrderExpiredEvent deserializedExpired =
                objectMapper.readValue(expiredJson, OrderExpiredEvent.class);
        assertThat(deserializedExpired.remainingQuantity()).isEqualTo(new BigDecimal("1.25000000"));
        assertThat(deserializedExpired.quoteAmount()).isEqualTo(new BigDecimal("80000.00000000"));
    }

    @Test
    @DisplayName("OrderCommand polymorphic serialization and deserialization works via commandType")
    void shouldPolymorphicallySerializeAndDeserializeOrderCommands() throws Exception {
        UUID placeCmdId = UUID.randomUUID();
        UUID cancelCmdId = UUID.randomUUID();
        UUID orderId = UUID.randomUUID();
        UUID userId = UUID.randomUUID();
        Instant now = Instant.parse("2026-09-22T10:15:30.00Z");

        OrderCommand placeCmd =
                new PlaceOrderCommand(
                        placeCmdId,
                        now,
                        "trace-place",
                        orderId,
                        userId,
                        "client-1",
                        "BTC_USDT",
                        OrderSide.BUY,
                        OrderType.LIMIT,
                        new BigDecimal("65000.00000000"),
                        new BigDecimal("1.00000000"),
                        TimeInForce.GTC,
                        null);

        String placeJson = objectMapper.writeValueAsString(placeCmd);
        JsonNode placeNode = objectMapper.readTree(placeJson);
        assertThat(placeNode.get("commandType").asText()).isEqualTo("PLACE_ORDER");

        OrderCommand deserializedPlace = objectMapper.readValue(placeJson, OrderCommand.class);
        assertThat(deserializedPlace).isInstanceOf(PlaceOrderCommand.class);
        assertThat(deserializedPlace.commandId()).isEqualTo(placeCmdId);
        assertThat(deserializedPlace.orderId()).isEqualTo(orderId);

        OrderCommand cancelCmd =
                new CancelOrderCommand(
                        cancelCmdId, now, "trace-cancel", orderId, userId, "BTC_USDT");

        String cancelJson = objectMapper.writeValueAsString(cancelCmd);
        JsonNode cancelNode = objectMapper.readTree(cancelJson);
        assertThat(cancelNode.get("commandType").asText()).isEqualTo("CANCEL_ORDER");

        OrderCommand deserializedCancel = objectMapper.readValue(cancelJson, OrderCommand.class);
        assertThat(deserializedCancel).isInstanceOf(CancelOrderCommand.class);
        assertThat(deserializedCancel.commandId()).isEqualTo(cancelCmdId);
        assertThat(deserializedCancel.symbol()).isEqualTo(Symbol.of("BTC_USDT"));

        // Java 21 exhaustiveness test
        String cmdAction =
                switch (deserializedCancel) {
                    case PlaceOrderCommand p -> "PLACE";
                    case CancelOrderCommand c -> "CANCEL";
                };
        assertThat(cmdAction).isEqualTo("CANCEL");
    }

    @Test
    @DisplayName(
            "TradeParticipant serializes orderPrice and releasedQuoteAmount for zero-lookup settlement")
    void shouldSerializeTradeParticipantSettlementFields() throws Exception {
        UUID orderId = UUID.randomUUID();
        UUID userId = UUID.randomUUID();

        TradeParticipant participant =
                new TradeParticipant(
                        orderId,
                        userId,
                        OrderSide.BUY,
                        new BigDecimal("2.50000000"),
                        "USDT",
                        OrderStatus.FILLED,
                        new BigDecimal("1.00000000"),
                        new BigDecimal("65000.00000000"),
                        new BigDecimal("500.00000000"));

        assertThat(participant.orderPrice()).isEqualTo(new BigDecimal("65000.00000000"));
        assertThat(participant.releasedQuoteAmount()).isEqualTo(new BigDecimal("500.00000000"));

        String json = objectMapper.writeValueAsString(participant);
        JsonNode node = objectMapper.readTree(json);
        assertThat(node.get("orderPrice").asText()).isEqualTo("65000.00000000");
        assertThat(node.get("releasedQuoteAmount").asText()).isEqualTo("500.00000000");

        TradeParticipant deserialized = objectMapper.readValue(json, TradeParticipant.class);
        assertThat(deserialized).isEqualTo(participant);
    }

    @Test
    @DisplayName(
            "PlaceOrderCommand enforces order type specific invariants and defaults timeInForce")
    void shouldEnforcePlaceOrderCommandInvariants() {
        UUID cmdId = UUID.randomUUID();
        UUID orderId = UUID.randomUUID();
        UUID userId = UUID.randomUUID();
        Instant now = Instant.now();

        // MARKET order defaults timeInForce to IOC and rejects price/stopPrice
        PlaceOrderCommand marketCmd =
                new PlaceOrderCommand(
                        cmdId,
                        now,
                        "trace",
                        orderId,
                        userId,
                        null,
                        "BTC_USDT",
                        OrderSide.BUY,
                        OrderType.MARKET,
                        null,
                        new BigDecimal("0.50000000"),
                        null,
                        null);
        assertThat(marketCmd.timeInForce()).isEqualTo(TimeInForce.IOC);

        assertThatThrownBy(
                        () ->
                                new PlaceOrderCommand(
                                        cmdId,
                                        now,
                                        "trace",
                                        orderId,
                                        userId,
                                        null,
                                        "BTC_USDT",
                                        OrderSide.BUY,
                                        OrderType.MARKET,
                                        new BigDecimal("60000.00"),
                                        new BigDecimal("0.50000000"),
                                        null,
                                        null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("MARKET orders must not specify a price");

        assertThatThrownBy(
                        () ->
                                new PlaceOrderCommand(
                                        cmdId,
                                        now,
                                        "trace",
                                        orderId,
                                        userId,
                                        null,
                                        "BTC_USDT",
                                        OrderSide.BUY,
                                        OrderType.MARKET,
                                        null,
                                        new BigDecimal("0.50000000"),
                                        TimeInForce.GTC,
                                        null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("MARKET orders only support IOC time-in-force");

        // LIMIT order defaults timeInForce to GTC and rejects stopPrice
        PlaceOrderCommand limitCmd =
                new PlaceOrderCommand(
                        cmdId,
                        now,
                        "trace",
                        orderId,
                        userId,
                        null,
                        "BTC_USDT",
                        OrderSide.SELL,
                        OrderType.LIMIT,
                        new BigDecimal("66000.00"),
                        new BigDecimal("0.50000000"),
                        null,
                        null);
        assertThat(limitCmd.timeInForce()).isEqualTo(TimeInForce.GTC);

        assertThatThrownBy(
                        () ->
                                new PlaceOrderCommand(
                                        cmdId,
                                        now,
                                        "trace",
                                        orderId,
                                        userId,
                                        null,
                                        "BTC_USDT",
                                        OrderSide.SELL,
                                        OrderType.LIMIT,
                                        new BigDecimal("66000.00"),
                                        new BigDecimal("0.50000000"),
                                        TimeInForce.GTC,
                                        new BigDecimal("65000.00")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("LIMIT orders must not specify a stopPrice");

        // STOP_LIMIT order requires both price and stopPrice
        assertThatThrownBy(
                        () ->
                                new PlaceOrderCommand(
                                        cmdId,
                                        now,
                                        "trace",
                                        orderId,
                                        userId,
                                        null,
                                        "BTC_USDT",
                                        OrderSide.BUY,
                                        OrderType.STOP_LIMIT,
                                        new BigDecimal("65000.00"),
                                        new BigDecimal("0.50000000"),
                                        TimeInForce.GTC,
                                        null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("STOP_LIMIT orders require a non-null stopPrice");
    }

    @Test
    @DisplayName(
            "DomainEvent polymorphic deserialization rejects malformed JSON or unknown eventType")
    void shouldRejectMalformedOrUnknownEventTypeJson() {
        String malformedJson = "{ \"eventType\": \"ORDER_ACCEPTED\", ";
        assertThatThrownBy(() -> objectMapper.readValue(malformedJson, DomainEvent.class))
                .isInstanceOf(JsonParseException.class);

        String unknownEventTypeJson =
                """
                {
                  "eventType": "UNKNOWN_EVENT_TYPE",
                  "eventId": "11111111-1111-1111-1111-111111111111"
                }
                """;
        assertThatThrownBy(() -> objectMapper.readValue(unknownEventTypeJson, DomainEvent.class))
                .isInstanceOf(InvalidTypeIdException.class);
    }
}
