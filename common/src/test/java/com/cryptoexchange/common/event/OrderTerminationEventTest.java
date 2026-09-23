package com.cryptoexchange.common.event;

import static org.assertj.core.api.Assertions.assertThat;

import com.cryptoexchange.common.enums.CancellationReason;
import com.cryptoexchange.common.enums.ErrorCode;
import com.cryptoexchange.common.enums.OrderSide;
import com.cryptoexchange.common.model.Symbol;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class OrderTerminationEventTest {

    private ObjectMapper objectMapper;

    @BeforeEach
    void setUp() {
        objectMapper = new ObjectMapper();
        objectMapper.registerModule(new JavaTimeModule());
    }

    @Test
    @DisplayName(
            "OrderCancelledEvent, OrderExpiredEvent, and OrderRejectedEvent implement OrderTerminationEvent")
    void shouldImplementOrderTerminationEvent() {
        UUID orderId = UUID.randomUUID();
        UUID userId = UUID.randomUUID();
        Symbol symbol = Symbol.of("BTC_USDT");
        BigDecimal price = new BigDecimal("65000.00");
        BigDecimal qty = new BigDecimal("0.50");
        BigDecimal quote = new BigDecimal("32500.00");

        OrderTerminationEvent cancelled =
                new OrderCancelledEvent(
                        UUID.randomUUID(),
                        Instant.now(),
                        "trace-1",
                        orderId,
                        userId,
                        symbol,
                        OrderSide.BUY,
                        price,
                        qty,
                        quote,
                        CancellationReason.USER_REQUESTED);

        OrderTerminationEvent expired =
                new OrderExpiredEvent(
                        UUID.randomUUID(),
                        Instant.now(),
                        "trace-2",
                        orderId,
                        userId,
                        symbol,
                        OrderSide.BUY,
                        price,
                        qty,
                        quote);

        OrderTerminationEvent rejected =
                new OrderRejectedEvent(
                        UUID.randomUUID(),
                        Instant.now(),
                        "trace-3",
                        orderId,
                        userId,
                        symbol,
                        OrderSide.BUY,
                        price,
                        qty,
                        quote,
                        ErrorCode.CIRCUIT_BREAKER_TRIGGERED,
                        "Price limit exceeded");

        for (OrderTerminationEvent event :
                new OrderTerminationEvent[] {cancelled, expired, rejected}) {
            assertThat(event.orderId()).isEqualTo(orderId);
            assertThat(event.userId()).isEqualTo(userId);
            assertThat(event.symbol()).isEqualTo(symbol);
            assertThat(event.side()).isEqualTo(OrderSide.BUY);
            assertThat(event.price()).isEqualTo(price);
            assertThat(event.remainingQuantity()).isEqualTo(qty);
            assertThat(event.quoteAmount()).isEqualTo(quote);
        }
    }

    @Test
    @DisplayName(
            "Java 21 pattern matching exhaustively evaluates sealed OrderTerminationEvent types")
    void shouldExhaustivelyMatchOrderTerminationEvent() {
        OrderTerminationEvent event =
                new OrderCancelledEvent(
                        UUID.randomUUID(),
                        Instant.now(),
                        "trace-1",
                        UUID.randomUUID(),
                        UUID.randomUUID(),
                        Symbol.of("BTC_USDT"),
                        OrderSide.BUY,
                        new BigDecimal("65000.00"),
                        new BigDecimal("0.25"),
                        null,
                        CancellationReason.USER_REQUESTED);

        String type =
                switch (event) {
                    case OrderCancelledEvent c -> "CANCELLED";
                    case OrderExpiredEvent e -> "EXPIRED";
                    case OrderRejectedEvent r -> "REJECTED";
                };

        assertThat(type).isEqualTo("CANCELLED");
    }

    @Test
    @DisplayName("Polymorphic deserialization directly to OrderTerminationEvent works")
    void shouldPolymorphicallyDeserializeOrderTerminationEvent() throws Exception {
        OrderTerminationEvent cancelled =
                new OrderCancelledEvent(
                        UUID.randomUUID(),
                        Instant.now(),
                        "trace-1",
                        UUID.randomUUID(),
                        UUID.randomUUID(),
                        Symbol.of("BTC_USDT"),
                        OrderSide.BUY,
                        new BigDecimal("65000.00"),
                        new BigDecimal("0.25"),
                        null,
                        CancellationReason.USER_REQUESTED);

        String json = objectMapper.writeValueAsString(cancelled);
        OrderTerminationEvent deserialized =
                objectMapper.readValue(json, OrderTerminationEvent.class);

        assertThat(deserialized).isInstanceOf(OrderCancelledEvent.class);
        assertThat(deserialized.orderId()).isEqualTo(cancelled.orderId());
        assertThat(deserialized.symbol()).isEqualTo(cancelled.symbol());
    }
}
