package com.cryptoexchange.marketdata.port;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import com.cryptoexchange.common.enums.CandleInterval;
import com.cryptoexchange.common.enums.OrderSide;
import com.cryptoexchange.common.model.Symbol;
import com.cryptoexchange.marketdata.domain.reference.PriceLevel;
import com.cryptoexchange.marketdata.domain.reference.ReferenceCandle;
import com.cryptoexchange.marketdata.domain.reference.ReferenceOrderBook;
import com.cryptoexchange.marketdata.domain.reference.ReferenceTicker;
import com.cryptoexchange.marketdata.domain.reference.ReferenceTrade;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class CompositeMarketDataStreamListenerTest {

    private MarketDataStreamListener delegate1;
    private MarketDataStreamListener delegate2;
    private CompositeMarketDataStreamListener composite;

    private final Symbol btcUsdt = Symbol.of("BTC_USDT");

    @BeforeEach
    void setUp() {
        delegate1 = mock(MarketDataStreamListener.class);
        delegate2 = mock(MarketDataStreamListener.class);
        composite = new CompositeMarketDataStreamListener(List.of(delegate1, delegate2));
    }

    @Test
    void shouldExcludeSelfFromDelegates() {
        CompositeMarketDataStreamListener nested =
                new CompositeMarketDataStreamListener(List.of(delegate1, composite));
        assertThat(nested.getDelegates()).containsExactly(delegate1);
    }

    @Test
    void shouldDispatchTradeToAllDelegates() {
        ReferenceTrade trade =
                new ReferenceTrade(
                        btcUsdt,
                        BigDecimal.valueOf(28000),
                        BigDecimal.ONE,
                        Instant.now(),
                        OrderSide.BUY,
                        "1");

        composite.onTrade(trade);

        verify(delegate1).onTrade(trade);
        verify(delegate2).onTrade(trade);
    }

    @Test
    void shouldDispatchCandleToAllDelegates() {
        ReferenceCandle candle =
                new ReferenceCandle(
                        btcUsdt,
                        CandleInterval.ONE_MINUTE,
                        Instant.now(),
                        Instant.now().plusSeconds(60),
                        BigDecimal.TEN,
                        BigDecimal.TEN,
                        BigDecimal.TEN,
                        BigDecimal.TEN,
                        BigDecimal.ONE,
                        true);

        composite.onCandle(candle);

        verify(delegate1).onCandle(candle);
        verify(delegate2).onCandle(candle);
    }

    @Test
    void shouldDispatchTickerToAllDelegates() {
        ReferenceTicker ticker =
                new ReferenceTicker(
                        btcUsdt,
                        BigDecimal.TEN,
                        BigDecimal.ONE,
                        BigDecimal.ONE,
                        BigDecimal.TEN,
                        BigDecimal.ONE,
                        BigDecimal.ONE,
                        BigDecimal.TEN,
                        BigDecimal.ONE,
                        BigDecimal.TEN,
                        Instant.now());

        composite.onTicker(ticker);

        verify(delegate1).onTicker(ticker);
        verify(delegate2).onTicker(ticker);
    }

    @Test
    void shouldDispatchOrderBookToAllDelegates() {
        ReferenceOrderBook orderBook =
                new ReferenceOrderBook(
                        btcUsdt,
                        100L,
                        List.of(new PriceLevel(BigDecimal.TEN, BigDecimal.ONE)),
                        List.of(new PriceLevel(BigDecimal.TEN, BigDecimal.ONE)),
                        Instant.now());

        composite.onOrderBook(orderBook);

        verify(delegate1).onOrderBook(orderBook);
        verify(delegate2).onOrderBook(orderBook);
    }

    @Test
    void shouldIsolateExceptionsFromFailingDelegates() {
        doThrow(new RuntimeException("Delegate 1 exploded"))
                .when(delegate1)
                .onTicker(org.mockito.ArgumentMatchers.any());

        ReferenceTicker ticker =
                new ReferenceTicker(
                        btcUsdt,
                        BigDecimal.TEN,
                        BigDecimal.ONE,
                        BigDecimal.ONE,
                        BigDecimal.TEN,
                        BigDecimal.ONE,
                        BigDecimal.ONE,
                        BigDecimal.TEN,
                        BigDecimal.ONE,
                        BigDecimal.TEN,
                        Instant.now());

        // Should not throw, and delegate2 must still receive the event
        composite.onTicker(ticker);

        verify(delegate2).onTicker(ticker);
    }
}
