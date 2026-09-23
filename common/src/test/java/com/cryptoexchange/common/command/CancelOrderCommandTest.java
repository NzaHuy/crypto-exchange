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
}
