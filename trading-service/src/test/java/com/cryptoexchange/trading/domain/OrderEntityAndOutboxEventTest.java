package com.cryptoexchange.trading.domain;

import static org.assertj.core.api.Assertions.assertThat;

import com.cryptoexchange.common.enums.OrderSide;
import com.cryptoexchange.common.enums.OrderStatus;
import com.cryptoexchange.common.enums.OrderType;
import com.cryptoexchange.common.enums.TimeInForce;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class OrderEntityAndOutboxEventTest {

    @Test
    @DisplayName("OrderEntity exposes all fields and compares equality by ID")
    void shouldVerifyOrderEntityPropertiesAndEquality() {
        UUID id = UUID.randomUUID();
        UUID userId = UUID.randomUUID();
        Instant now = Instant.now();

        OrderEntity order1 =
                new OrderEntity(
                        id,
                        "cli-1",
                        userId,
                        "BTC_USDT",
                        OrderSide.BUY,
                        OrderType.LIMIT,
                        TimeInForce.GTC,
                        new BigDecimal("50000.00"),
                        new BigDecimal("0.10000"),
                        null,
                        OrderStatus.PENDING_NEW,
                        now,
                        now);

        OrderEntity order2 =
                new OrderEntity(
                        id,
                        "cli-2",
                        userId,
                        "BTC_USDT",
                        OrderSide.BUY,
                        OrderType.LIMIT,
                        TimeInForce.GTC,
                        new BigDecimal("50000.00"),
                        new BigDecimal("0.10000"),
                        null,
                        OrderStatus.PENDING_NEW,
                        now,
                        now);

        assertThat(order1.getId()).isEqualTo(id);
        assertThat(order1.getClientOrderId()).isEqualTo("cli-1");
        assertThat(order1.getUserId()).isEqualTo(userId);
        assertThat(order1.getSymbol()).isEqualTo("BTC_USDT");
        assertThat(order1.getSide()).isEqualTo(OrderSide.BUY);
        assertThat(order1.getType()).isEqualTo(OrderType.LIMIT);
        assertThat(order1.getTimeInForce()).isEqualTo(TimeInForce.GTC);
        assertThat(order1.getPrice()).isEqualByComparingTo("50000.00");
        assertThat(order1.getQuantity()).isEqualByComparingTo("0.10000");
        assertThat(order1.getStopPrice()).isNull();
        assertThat(order1.getStatus()).isEqualTo(OrderStatus.PENDING_NEW);
        assertThat(order1.getFilledQuantity()).isEqualByComparingTo("0");
        assertThat(order1.getFilledQuoteQuantity()).isEqualByComparingTo("0");
        assertThat(order1.getAvgPrice()).isEqualByComparingTo("0");
        assertThat(order1.getTotalFee()).isEqualByComparingTo("0");
        assertThat(order1.getFeeAsset()).isNull();
        assertThat(order1.getCreatedAt()).isEqualTo(now);
        assertThat(order1.getUpdatedAt()).isEqualTo(now);

        assertThat(order1).isEqualTo(order1);
        assertThat(order1).isEqualTo(order2);
        assertThat(order1).isNotEqualTo("other");
        assertThat(order1.hashCode()).isEqualTo(order2.hashCode());
    }

    @Test
    @DisplayName("OutboxEvent initializes in PENDING status and compares equality by ID")
    void shouldVerifyOutboxEventPropertiesAndEquality() {
        UUID id = UUID.randomUUID();
        Instant now = Instant.now();

        OutboxEvent event1 =
                new OutboxEvent(
                        id,
                        "ORDER",
                        "order-1",
                        "PLACE_ORDER",
                        "trading.order-commands",
                        "BTC_USDT",
                        "{\"commandType\":\"PLACE_ORDER\"}",
                        now);
        OutboxEvent event2 =
                new OutboxEvent(
                        id,
                        "ORDER",
                        "order-1",
                        "PLACE_ORDER",
                        "trading.order-commands",
                        "BTC_USDT",
                        "{\"commandType\":\"PLACE_ORDER\"}",
                        now);

        assertThat(event1.getId()).isEqualTo(id);
        assertThat(event1.getAggregateType()).isEqualTo("ORDER");
        assertThat(event1.getAggregateId()).isEqualTo("order-1");
        assertThat(event1.getEventType()).isEqualTo("PLACE_ORDER");
        assertThat(event1.getTopic()).isEqualTo("trading.order-commands");
        assertThat(event1.getPartitionKey()).isEqualTo("BTC_USDT");
        assertThat(event1.getPayload()).contains("PLACE_ORDER");
        assertThat(event1.getStatus()).isEqualTo(OutboxEventStatus.PENDING);
        assertThat(event1.getRetryCount()).isZero();
        assertThat(event1.getCreatedAt()).isEqualTo(now);
        assertThat(event1.getPublishedAt()).isNull();

        assertThat(event1).isEqualTo(event1);
        assertThat(event1).isEqualTo(event2);
        assertThat(event1).isNotEqualTo("other");
        assertThat(event1.hashCode()).isEqualTo(event2.hashCode());
    }
}
