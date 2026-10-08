package com.cryptoexchange.marketdata.port;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;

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

class LoggingMarketDataStreamListenerTest {

    private LoggingMarketDataStreamListener listener;

    @BeforeEach
    void setUp() {
        listener = new LoggingMarketDataStreamListener();
    }

    @Test
    void shouldLogStartupWarningWithoutError() {
        assertDoesNotThrow(() -> listener.warnFallbackActive());
    }

    @Test
    void shouldHandleTradeEventWithoutError() {
        ReferenceTrade trade =
                new ReferenceTrade(
                        Symbol.of("BTC_USDT"),
                        BigDecimal.valueOf(50000),
                        BigDecimal.ONE,
                        Instant.now(),
                        OrderSide.BUY,
                        "ext-1");
        assertDoesNotThrow(() -> listener.onTrade(trade));
    }

    @Test
    void shouldHandleCandleEventWithoutError() {
        ReferenceCandle candle =
                new ReferenceCandle(
                        Symbol.of("BTC_USDT"),
                        CandleInterval.ONE_MINUTE,
                        Instant.now(),
                        Instant.now().plusSeconds(60),
                        BigDecimal.valueOf(50000),
                        BigDecimal.valueOf(50500),
                        BigDecimal.valueOf(49900),
                        BigDecimal.valueOf(50200),
                        BigDecimal.valueOf(10),
                        true);
        assertDoesNotThrow(() -> listener.onCandle(candle));
    }

    @Test
    void shouldHandleTickerEventWithoutError() {
        ReferenceTicker ticker =
                new ReferenceTicker(
                        Symbol.of("BTC_USDT"),
                        BigDecimal.valueOf(50000),
                        BigDecimal.valueOf(1000),
                        BigDecimal.valueOf(2.0),
                        BigDecimal.valueOf(51000),
                        BigDecimal.valueOf(49000),
                        BigDecimal.valueOf(100),
                        BigDecimal.valueOf(5000000),
                        BigDecimal.valueOf(49999),
                        BigDecimal.valueOf(50001),
                        Instant.now());
        assertDoesNotThrow(() -> listener.onTicker(ticker));
    }

    @Test
    void shouldHandleOrderBookEventWithoutError() {
        ReferenceOrderBook orderBook =
                new ReferenceOrderBook(
                        Symbol.of("BTC_USDT"),
                        12345L,
                        List.of(new PriceLevel(BigDecimal.valueOf(49900), BigDecimal.ONE)),
                        List.of(new PriceLevel(BigDecimal.valueOf(50100), BigDecimal.ONE)),
                        Instant.now());
        assertDoesNotThrow(() -> listener.onOrderBook(orderBook));
    }
}
