package com.cryptoexchange.trading.service;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.cryptoexchange.common.enums.OrderSide;
import com.cryptoexchange.common.enums.OrderStatus;
import com.cryptoexchange.common.event.TradeExecutedEvent;
import com.cryptoexchange.common.event.TradeParticipant;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;

class TradingDbProjectionTest {

    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final TradingDbProjection projection = new TradingDbProjection(jdbc);

    @Test
    void duplicateEventStopsBeforeWritingTradeOrOrders() {
        when(jdbc.update(anyString(), any(Object[].class))).thenReturn(0);

        projection.apply(trade(new BigDecimal("120")));

        verify(jdbc, times(1)).update(anyString(), any(Object[].class));
    }

    @Test
    void classifiesAQuoteOverflowAsInvalidInput() {
        when(jdbc.update(anyString(), any(Object[].class))).thenReturn(1);
        TradeExecutedEvent event = trade(new BigDecimal("50000000000"));

        assertThatThrownBy(() -> projection.apply(event))
                .isInstanceOf(IllegalArgumentException.class)
                .hasCauseInstanceOf(ArithmeticException.class);
        verify(jdbc, times(1)).update(anyString(), any(Object[].class));
    }

    @Test
    void failsTheTradeIfAnOrderHasNotProjectedItsPrecedingFills() {
        when(jdbc.update(anyString(), any(Object[].class))).thenReturn(1, 1, 0);
        TradeExecutedEvent event = trade(new BigDecimal("120"));

        assertThatThrownBy(() -> projection.apply(event))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining(event.buyer().orderId().toString())
                .hasMessageContaining("expected filled quantity 1");
        verify(jdbc, times(3)).update(anyString(), any(Object[].class));
    }

    private static TradeExecutedEvent trade(BigDecimal price) {
        BigDecimal cumulative = new BigDecimal("3");
        TradeParticipant maker =
                new TradeParticipant(
                        UUID.randomUUID(),
                        UUID.randomUUID(),
                        OrderSide.SELL,
                        BigDecimal.ZERO,
                        "USDT",
                        OrderStatus.FILLED,
                        cumulative,
                        price,
                        null);
        TradeParticipant taker =
                new TradeParticipant(
                        UUID.randomUUID(),
                        UUID.randomUUID(),
                        OrderSide.BUY,
                        BigDecimal.ZERO,
                        "BTC",
                        OrderStatus.FILLED,
                        cumulative,
                        price,
                        null);
        return new TradeExecutedEvent(
                UUID.randomUUID(),
                Instant.EPOCH,
                null,
                UUID.randomUUID(),
                "BTC_USDT",
                price,
                new BigDecimal("2"),
                1,
                maker,
                taker);
    }
}
