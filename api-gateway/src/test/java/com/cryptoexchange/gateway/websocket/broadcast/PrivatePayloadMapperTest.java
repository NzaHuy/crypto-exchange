package com.cryptoexchange.gateway.websocket.broadcast;

import static org.assertj.core.api.Assertions.assertThat;

import com.cryptoexchange.common.enums.BalanceUpdateReason;
import com.cryptoexchange.common.enums.CancellationReason;
import com.cryptoexchange.common.enums.ErrorCode;
import com.cryptoexchange.common.enums.OrderSide;
import com.cryptoexchange.common.enums.OrderStatus;
import com.cryptoexchange.common.enums.OrderType;
import com.cryptoexchange.common.enums.TimeInForce;
import com.cryptoexchange.common.event.BalanceUpdatedEvent;
import com.cryptoexchange.common.event.OrderAcceptedEvent;
import com.cryptoexchange.common.event.OrderCancelledEvent;
import com.cryptoexchange.common.event.OrderExpiredEvent;
import com.cryptoexchange.common.event.OrderRejectedEvent;
import com.cryptoexchange.common.event.OrderTriggeredEvent;
import com.cryptoexchange.common.event.TradeExecutedEvent;
import com.cryptoexchange.common.event.TradeParticipant;
import com.cryptoexchange.common.model.Symbol;
import com.cryptoexchange.gateway.websocket.model.PrivateBalancePayload;
import com.cryptoexchange.gateway.websocket.model.PrivateOrderPayload;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class PrivatePayloadMapperTest {

    private static final Instant NOW = Instant.ofEpochMilli(1700000123456L);
    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    @DisplayName("Maps OrderAcceptedEvent to readable camelCase payload without userId or nulls")
    void mapsOrderAcceptedEvent() throws Exception {
        OrderAcceptedEvent event =
                new OrderAcceptedEvent(
                        UUID.randomUUID(),
                        NOW,
                        "trace-1",
                        UUID.randomUUID(),
                        UUID.randomUUID(),
                        "cid-1",
                        Symbol.of("BTC_USDT"),
                        OrderSide.BUY,
                        OrderType.LIMIT,
                        new BigDecimal("65000.00"),
                        new BigDecimal("0.25"),
                        TimeInForce.GTC,
                        null,
                        OrderStatus.PARTIALLY_FILLED);

        PrivateOrderPayload payload = PrivatePayloadMapper.toOrderPayload(event);
        JsonNode json = objectMapper.readTree(objectMapper.writeValueAsString(payload));

        assertThat(json.get("eventType").asText()).isEqualTo("ORDER_ACCEPTED");
        assertThat(json.get("eventId").asText()).isEqualTo(event.eventId().toString());
        assertThat(json.get("orderId").asText()).isEqualTo(event.orderId().toString());
        assertThat(json.get("clientOrderId").asText()).isEqualTo("cid-1");
        assertThat(json.get("symbol").asText()).isEqualTo("BTC_USDT");
        assertThat(json.get("side").asText()).isEqualTo("BUY");
        assertThat(json.get("type").asText()).isEqualTo("LIMIT");
        assertThat(json.get("timeInForce").asText()).isEqualTo("GTC");
        assertThat(json.get("status").asText()).isEqualTo("PARTIALLY_FILLED");
        assertThat(json.get("price").asText()).isEqualTo("65000.00");
        assertThat(json.get("quantity").asText()).isEqualTo("0.25");
        assertThat(json.get("timestamp").asLong()).isEqualTo(1700000123456L);
        assertThat(json.has("userId")).isFalse();
        assertThat(json.has("tradeId")).isFalse();
        assertThat(json.has("stopPrice")).isFalse();
    }

    @Test
    @DisplayName("Maps OrderTriggeredEvent with STOP_LIMIT type and stopPrice")
    void mapsOrderTriggeredEvent() {
        OrderTriggeredEvent event =
                new OrderTriggeredEvent(
                        UUID.randomUUID(),
                        NOW,
                        "trace-2",
                        UUID.randomUUID(),
                        UUID.randomUUID(),
                        "cid-stop",
                        Symbol.of("BTC_USDT"),
                        OrderSide.SELL,
                        new BigDecimal("64000.00"),
                        new BigDecimal("0.10"),
                        TimeInForce.GTC,
                        new BigDecimal("64500.00"),
                        OrderStatus.TRIGGERED);

        PrivateOrderPayload.Lifecycle payload =
                (PrivateOrderPayload.Lifecycle) PrivatePayloadMapper.toOrderPayload(event);

        assertThat(payload.eventType()).isEqualTo("ORDER_TRIGGERED");
        assertThat(payload.type()).isEqualTo("STOP_LIMIT");
        assertThat(payload.stopPrice()).isEqualTo("64500.00");
        assertThat(payload.status()).isEqualTo("TRIGGERED");
    }

    @Test
    @DisplayName(
            "Maps TradeExecutedEvent separately for maker and taker without counterparty leakage")
    void mapsTradeParticipantWithoutCounterpartyLeakage() throws Exception {
        UUID makerOrderId = UUID.randomUUID();
        UUID makerUserId = UUID.randomUUID();
        UUID takerOrderId = UUID.randomUUID();
        UUID takerUserId = UUID.randomUUID();

        TradeParticipant maker =
                new TradeParticipant(
                        makerOrderId,
                        makerUserId,
                        OrderSide.BUY,
                        new BigDecimal("0.00010000"),
                        "BTC",
                        OrderStatus.PARTIALLY_FILLED,
                        new BigDecimal("0.10000000"),
                        new BigDecimal("65000.00"),
                        BigDecimal.ZERO);
        TradeParticipant taker =
                new TradeParticipant(
                        takerOrderId,
                        takerUserId,
                        OrderSide.SELL,
                        new BigDecimal("6.50000000"),
                        "USDT",
                        OrderStatus.FILLED,
                        new BigDecimal("0.10000000"),
                        new BigDecimal("65000.00"),
                        BigDecimal.ZERO);
        TradeExecutedEvent trade =
                new TradeExecutedEvent(
                        UUID.randomUUID(),
                        NOW,
                        "trace-3",
                        UUID.randomUUID(),
                        "BTC_USDT",
                        new BigDecimal("65000.00"),
                        new BigDecimal("0.10000000"),
                        42L,
                        maker,
                        taker);

        PrivateOrderPayload makerPayload =
                PrivatePayloadMapper.toOrderPayload(trade, trade.maker(), true);
        JsonNode json = objectMapper.readTree(objectMapper.writeValueAsString(makerPayload));

        assertThat(json.get("eventType").asText()).isEqualTo("ORDER_TRADE");
        assertThat(json.get("orderId").asText()).isEqualTo(makerOrderId.toString());
        assertThat(json.get("side").asText()).isEqualTo("BUY");
        assertThat(json.get("status").asText()).isEqualTo("PARTIALLY_FILLED");
        assertThat(json.get("tradeId").asText()).isEqualTo(trade.tradeId().toString());
        assertThat(json.get("tradeSequence").asLong()).isEqualTo(42L);
        assertThat(json.get("executionPrice").asText()).isEqualTo("65000.00");
        assertThat(json.get("executionQuantity").asText()).isEqualTo("0.10000000");
        assertThat(json.get("orderPrice").asText()).isEqualTo("65000.00");
        assertThat(json.get("cumulativeFilledQuantity").asText()).isEqualTo("0.10000000");
        assertThat(json.get("fee").asText()).isEqualTo("0.00010000");
        assertThat(json.get("feeAsset").asText()).isEqualTo("BTC");
        assertThat(json.get("isMaker").asBoolean()).isTrue();
        assertThat(json.toString()).doesNotContain(takerOrderId.toString());
        assertThat(json.toString()).doesNotContain(takerUserId.toString());
        assertThat(json.toString()).doesNotContain(makerUserId.toString());
    }

    @Test
    @DisplayName("Maps termination events (CANCELLED, EXPIRED, REJECTED) accurately")
    void mapsOrderTerminationEvents() {
        UUID orderId = UUID.randomUUID();
        UUID userId = UUID.randomUUID();

        OrderCancelledEvent cancelled =
                new OrderCancelledEvent(
                        UUID.randomUUID(),
                        NOW,
                        null,
                        orderId,
                        userId,
                        Symbol.of("BTC_USDT"),
                        OrderSide.BUY,
                        new BigDecimal("65000.00"),
                        new BigDecimal("0.40"),
                        new BigDecimal("26000.00"),
                        CancellationReason.USER_REQUESTED,
                        new BigDecimal("0.10"));
        PrivateOrderPayload.Termination cancelledPayload =
                (PrivateOrderPayload.Termination) PrivatePayloadMapper.toOrderPayload(cancelled);
        assertThat(cancelledPayload.eventType()).isEqualTo("ORDER_CANCELLED");
        assertThat(cancelledPayload.status()).isEqualTo("CANCELLED");
        assertThat(cancelledPayload.remainingQuantity()).isEqualTo("0.40");
        assertThat(cancelledPayload.filledQuantity()).isEqualTo("0.10");
        assertThat(cancelledPayload.reason()).isEqualTo("USER_REQUESTED");

        OrderExpiredEvent expired =
                new OrderExpiredEvent(
                        UUID.randomUUID(),
                        NOW,
                        null,
                        orderId,
                        userId,
                        Symbol.of("BTC_USDT"),
                        OrderSide.BUY,
                        null,
                        new BigDecimal("0.20"),
                        null,
                        new BigDecimal("0.30"));
        PrivateOrderPayload.Termination expiredPayload =
                (PrivateOrderPayload.Termination) PrivatePayloadMapper.toOrderPayload(expired);
        assertThat(expiredPayload.eventType()).isEqualTo("ORDER_EXPIRED");
        assertThat(expiredPayload.status()).isEqualTo("EXPIRED");
        assertThat(expiredPayload.price()).isNull();
        assertThat(expiredPayload.remainingQuantity()).isEqualTo("0.20");
        assertThat(expiredPayload.filledQuantity()).isEqualTo("0.30");

        OrderRejectedEvent rejected =
                new OrderRejectedEvent(
                        UUID.randomUUID(),
                        NOW,
                        null,
                        orderId,
                        userId,
                        "BTC_USDT",
                        OrderSide.SELL,
                        new BigDecimal("65000.00"),
                        new BigDecimal("0.50"),
                        null,
                        ErrorCode.INVALID_INPUT,
                        "FOK cannot be filled");
        PrivateOrderPayload.Termination rejectedPayload =
                (PrivateOrderPayload.Termination) PrivatePayloadMapper.toOrderPayload(rejected);
        assertThat(rejectedPayload.eventType()).isEqualTo("ORDER_REJECTED");
        assertThat(rejectedPayload.status()).isEqualTo("REJECTED");
        assertThat(rejectedPayload.reasonCode()).isEqualTo("INVALID_INPUT");
        assertThat(rejectedPayload.reasonMessage()).isEqualTo("FOK cannot be filled");
    }

    @Test
    @DisplayName("Maps BalanceUpdatedEvent to readable camelCase payload without userId")
    void mapsBalanceUpdatedEvent() throws Exception {
        UUID userId = UUID.randomUUID();
        BalanceUpdatedEvent event =
                new BalanceUpdatedEvent(
                        UUID.randomUUID(),
                        NOW,
                        "trace-bal",
                        userId,
                        BalanceUpdateReason.TRADE_SETTLEMENT,
                        "trade-99",
                        List.of(
                                BalanceUpdatedEvent.BalanceSnapshot.of(
                                        "USDT",
                                        new BigDecimal("9500.00000000"),
                                        new BigDecimal("0.00000000")),
                                BalanceUpdatedEvent.BalanceSnapshot.of(
                                        "BTC",
                                        new BigDecimal("0.09990000"),
                                        new BigDecimal("0.00000000"))));

        PrivateBalancePayload payload = PrivatePayloadMapper.toBalancePayload(event);
        JsonNode json = objectMapper.readTree(objectMapper.writeValueAsString(payload));

        assertThat(json.get("eventType").asText()).isEqualTo("BALANCE_UPDATED");
        assertThat(json.get("reason").asText()).isEqualTo("TRADE_SETTLEMENT");
        assertThat(json.get("referenceId").asText()).isEqualTo("trade-99");
        assertThat(json.get("timestamp").asLong()).isEqualTo(1700000123456L);
        assertThat(json.has("userId")).isFalse();
        assertThat(json.get("balances")).hasSize(2);
        assertThat(json.get("balances").get(0).get("asset").asText()).isEqualTo("USDT");
        assertThat(json.get("balances").get(0).get("total").asText()).isEqualTo("9500.00000000");
    }
}
