package com.cryptoexchange.common.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.cryptoexchange.common.model.Symbol;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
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

        assertThatThrownBy(() -> new CancelOrderCommand(null, now, "t", orderId, userId, symbol))
                .isInstanceOf(NullPointerException.class)
                .hasMessageContaining("commandId");

        assertThatThrownBy(() -> new CancelOrderCommand(cmdId, null, "t", orderId, userId, symbol))
                .isInstanceOf(NullPointerException.class)
                .hasMessageContaining("timestamp");

        assertThatThrownBy(() -> new CancelOrderCommand(cmdId, now, "t", null, userId, symbol))
                .isInstanceOf(NullPointerException.class)
                .hasMessageContaining("orderId");

        assertThatThrownBy(() -> new CancelOrderCommand(cmdId, now, "t", orderId, null, symbol))
                .isInstanceOf(NullPointerException.class)
                .hasMessageContaining("userId");

        assertThatThrownBy(
                        () ->
                                new CancelOrderCommand(
                                        cmdId, now, "t", orderId, userId, (Symbol) null))
                .isInstanceOf(NullPointerException.class)
                .hasMessageContaining("symbol");
    }

    @Test
    @DisplayName("CancelOrderCommand serializes and deserializes as JSON")
    void shouldSerializeAndDeserializeJson() throws Exception {
        ObjectMapper mapper = new ObjectMapper();
        mapper.registerModule(new JavaTimeModule());
        mapper.disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);

        CancelOrderCommand cmd =
                new CancelOrderCommand(
                        UUID.randomUUID(),
                        Instant.parse("2026-09-23T10:00:00Z"),
                        "trace-cancel",
                        UUID.randomUUID(),
                        UUID.randomUUID(),
                        Symbol.of("BTC_USDT"));

        String json = mapper.writeValueAsString(cmd);
        JsonNode node = mapper.readTree(json);
        assertThat(node.get("commandType").asText()).isEqualTo("CANCEL_ORDER");
        assertThat(node.get("symbol").asText()).isEqualTo("BTC_USDT");

        CancelOrderCommand deserialized = mapper.readValue(json, CancelOrderCommand.class);
        assertThat(deserialized).isEqualTo(cmd);
    }
}
