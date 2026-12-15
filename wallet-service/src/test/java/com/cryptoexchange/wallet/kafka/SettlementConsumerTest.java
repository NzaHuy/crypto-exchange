package com.cryptoexchange.wallet.kafka;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import com.cryptoexchange.common.enums.CancellationReason;
import com.cryptoexchange.common.enums.OrderSide;
import com.cryptoexchange.common.enums.OrderStatus;
import com.cryptoexchange.common.enums.OrderType;
import com.cryptoexchange.common.enums.TimeInForce;
import com.cryptoexchange.common.event.OrderAcceptedEvent;
import com.cryptoexchange.common.event.OrderCancelledEvent;
import com.cryptoexchange.common.event.OrderExpiredEvent;
import com.cryptoexchange.common.event.TradeExecutedEvent;
import com.cryptoexchange.common.event.TradeParticipant;
import com.cryptoexchange.common.model.Symbol;
import com.cryptoexchange.wallet.service.SettlementService;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class SettlementConsumerTest {

    private static final Symbol SYMBOL = Symbol.of("BTC_USDT");
    private static final Instant NOW = Instant.parse("2026-01-01T00:00:00Z");

    private final ObjectMapper mapper = new ObjectMapper().findAndRegisterModules();

    @Mock private SettlementService settlement;

    @Test
    void routesTradeAndTerminationPayloadsAndIgnoresAcceptance() throws Exception {
        UUID buyer = UUID.randomUUID();
        UUID order = UUID.randomUUID();
        TradeParticipant buy =
                new TradeParticipant(
                        order,
                        buyer,
                        OrderSide.BUY,
                        BigDecimal.ZERO,
                        "BTC",
                        OrderStatus.PARTIALLY_FILLED,
                        BigDecimal.ONE,
                        null,
                        null);
        TradeParticipant sell =
                new TradeParticipant(
                        UUID.randomUUID(),
                        UUID.randomUUID(),
                        OrderSide.SELL,
                        BigDecimal.ZERO,
                        "USDT",
                        OrderStatus.FILLED,
                        BigDecimal.ONE,
                        null,
                        null);
        TradeExecutedEvent trade =
                new TradeExecutedEvent(
                        UUID.randomUUID(),
                        NOW,
                        null,
                        UUID.randomUUID(),
                        SYMBOL,
                        BigDecimal.TEN,
                        BigDecimal.ONE,
                        1,
                        sell,
                        buy);
        OrderCancelledEvent cancel =
                new OrderCancelledEvent(
                        UUID.randomUUID(),
                        NOW,
                        null,
                        order,
                        buyer,
                        SYMBOL,
                        OrderSide.BUY,
                        BigDecimal.TEN,
                        BigDecimal.ONE,
                        BigDecimal.TEN,
                        CancellationReason.USER_REQUESTED,
                        BigDecimal.ONE);
        OrderExpiredEvent expire =
                new OrderExpiredEvent(
                        UUID.randomUUID(),
                        NOW,
                        null,
                        order,
                        buyer,
                        SYMBOL,
                        OrderSide.BUY,
                        null,
                        BigDecimal.ONE,
                        null,
                        BigDecimal.ONE);
        OrderAcceptedEvent accepted =
                new OrderAcceptedEvent(
                        UUID.randomUUID(),
                        NOW,
                        null,
                        order,
                        buyer,
                        null,
                        SYMBOL,
                        OrderSide.BUY,
                        OrderType.LIMIT,
                        BigDecimal.TEN,
                        BigDecimal.valueOf(2),
                        TimeInForce.GTC,
                        null);

        SettlementConsumer consumer = new SettlementConsumer(mapper, settlement);
        consumer.onEvent(mapper.writeValueAsString(accepted));
        verifyNoInteractions(settlement);
        consumer.onEvent(mapper.writeValueAsString(trade));
        consumer.onEvent(mapper.writeValueAsString(cancel));
        consumer.onEvent(mapper.writeValueAsString(expire));

        verify(settlement).settle(trade);
        verify(settlement).terminate(cancel);
        verify(settlement).terminate(expire);
    }

    @Test
    void propagatesInvalidPayloadForKafkaRetry() {
        SettlementConsumer consumer = new SettlementConsumer(mapper, settlement);
        assertThatThrownBy(() -> consumer.onEvent("{")).isInstanceOf(JsonProcessingException.class);
        verifyNoInteractions(settlement);
    }
}
