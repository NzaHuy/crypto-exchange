package com.cryptoexchange.common.command;

import static org.assertj.core.api.Assertions.assertThat;

import com.cryptoexchange.common.model.Symbol;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class CancelOrderCommandTest {

    @Test
    @DisplayName("CancelOrderCommand implements OrderCommand and preserves attributes")
    void shouldConstructCancelOrderCommand() {
        UUID cmdId = UUID.randomUUID();
        Instant now = Instant.now();
        UUID orderId = UUID.randomUUID();
        UUID userId = UUID.randomUUID();
        Symbol symbol = Symbol.of("BTC_USDT");

        CancelOrderCommand cmd =
                new CancelOrderCommand(cmdId, now, "trace-1", orderId, userId, symbol);

        assertThat(cmd).isInstanceOf(OrderCommand.class);
        assertThat(cmd.commandId()).isEqualTo(cmdId);
        assertThat(cmd.timestamp()).isEqualTo(now);
        assertThat(cmd.traceId()).isEqualTo("trace-1");
        assertThat(cmd.orderId()).isEqualTo(orderId);
        assertThat(cmd.userId()).isEqualTo(userId);
        assertThat(cmd.symbol()).isEqualTo(symbol);
    }

    @Test
    @DisplayName("CancelOrderCommand constructor accepts string symbol via overload")
    void shouldAcceptStringSymbolOverload() {
        CancelOrderCommand cmd =
                new CancelOrderCommand(
                        UUID.randomUUID(),
                        Instant.now(),
                        "trace-2",
                        UUID.randomUUID(),
                        UUID.randomUUID(),
                        "ETH_USDT");

        assertThat(cmd.symbol()).isEqualTo(Symbol.of("ETH_USDT"));
    }

    @Test
    @DisplayName("CancelOrderCommand enforces non-null invariants")
    void shouldEnforceNonNullInvariants() {
        UUID cmdId = UUID.randomUUID();
        Instant now = Instant.now();
        UUID orderId = UUID.randomUUID();
        UUID userId = UUID.randomUUID();
        Symbol symbol = Symbol.of("BTC_USDT");

        org.assertj.core.api.Assertions.assertThatThrownBy(
                        () -> new CancelOrderCommand(null, now, "t", orderId, userId, symbol))
                .isInstanceOf(NullPointerException.class)
                .hasMessageContaining("commandId");

        org.assertj.core.api.Assertions.assertThatThrownBy(
                        () -> new CancelOrderCommand(cmdId, null, "t", orderId, userId, symbol))
                .isInstanceOf(NullPointerException.class)
                .hasMessageContaining("timestamp");

        org.assertj.core.api.Assertions.assertThatThrownBy(
                        () -> new CancelOrderCommand(cmdId, now, "t", null, userId, symbol))
                .isInstanceOf(NullPointerException.class)
                .hasMessageContaining("orderId");

        org.assertj.core.api.Assertions.assertThatThrownBy(
                        () -> new CancelOrderCommand(cmdId, now, "t", orderId, null, symbol))
                .isInstanceOf(NullPointerException.class)
                .hasMessageContaining("userId");

        org.assertj.core.api.Assertions.assertThatThrownBy(
                        () ->
                                new CancelOrderCommand(
                                        cmdId, now, "t", orderId, userId, (Symbol) null))
                .isInstanceOf(NullPointerException.class)
                .hasMessageContaining("symbol");
    }

    @Test
    @DisplayName("CancelOrderCommand serializes and deserializes as JSON")
    void shouldSerializeAndDeserializeJson() throws Exception {
        com.fasterxml.jackson.databind.ObjectMapper mapper =
                new com.fasterxml.jackson.databind.ObjectMapper();
        mapper.registerModule(new com.fasterxml.jackson.datatype.jsr310.JavaTimeModule());
        mapper.disable(
                com.fasterxml.jackson.databind.SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);

        CancelOrderCommand cmd =
                new CancelOrderCommand(
                        UUID.randomUUID(),
                        Instant.parse("2026-09-23T10:00:00Z"),
                        "trace-cancel",
                        UUID.randomUUID(),
                        UUID.randomUUID(),
                        Symbol.of("BTC_USDT"));

        String json = mapper.writeValueAsString(cmd);
        com.fasterxml.jackson.databind.JsonNode node = mapper.readTree(json);
        assertThat(node.get("commandType").asText()).isEqualTo("CANCEL_ORDER");
        assertThat(node.get("symbol").asText()).isEqualTo("BTC_USDT");

        CancelOrderCommand deserialized = mapper.readValue(json, CancelOrderCommand.class);
        assertThat(deserialized).isEqualTo(cmd);
    }
}
