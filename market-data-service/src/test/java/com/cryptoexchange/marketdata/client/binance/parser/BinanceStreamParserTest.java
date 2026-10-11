package com.cryptoexchange.marketdata.client.binance.parser;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import com.cryptoexchange.common.enums.CandleInterval;
import com.cryptoexchange.common.enums.OrderSide;
import com.cryptoexchange.common.model.Symbol;
import com.cryptoexchange.marketdata.client.binance.config.BinanceProperties;
import com.cryptoexchange.marketdata.domain.reference.ReferenceCandle;
import com.cryptoexchange.marketdata.domain.reference.ReferenceOrderBook;
import com.cryptoexchange.marketdata.domain.reference.ReferenceTicker;
import com.cryptoexchange.marketdata.domain.reference.ReferenceTrade;
import com.cryptoexchange.marketdata.port.MarketDataStreamListener;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class BinanceStreamParserTest {

    private BinanceProperties properties;
    private SimpleMeterRegistry meterRegistry;
    private BinanceStreamParser parser;
    private MarketDataStreamListener listener;

    @BeforeEach
    void setUp() {
        properties = new BinanceProperties();
        properties.setSymbols(List.of("BTC_USDT", "ETH_USDT"));
        meterRegistry = new SimpleMeterRegistry();
        parser = new BinanceStreamParser(new ObjectMapper(), properties, meterRegistry);
        listener = mock(MarketDataStreamListener.class);
    }

    @Test
    void shouldParseTradeFrameCorrectly() {
        String payload =
                """
                {
                  "stream": "btcusdt@trade",
                  "data": {
                    "e": "trade",
                    "E": 1672515782136,
                    "s": "BTCUSDT",
                    "t": 12345678,
                    "p": "28500.50",
                    "q": "0.01500",
                    "T": 1672515782130,
                    "m": true,
                    "M": true
                  }
                }
                """;

        boolean result = parser.parseAndDispatch(payload, listener);
        assertThat(result).isTrue();

        ArgumentCaptor<ReferenceTrade> captor = ArgumentCaptor.forClass(ReferenceTrade.class);
        verify(listener).onTrade(captor.capture());

        ReferenceTrade trade = captor.getValue();
        assertThat(trade.symbol()).isEqualTo(Symbol.of("BTC_USDT"));
        assertThat(trade.price()).isEqualTo(new BigDecimal("28500.50"));
        assertThat(trade.quantity()).isEqualTo(new BigDecimal("0.01500"));
        assertThat(trade.timestamp()).isEqualTo(Instant.ofEpochMilli(1672515782130L));
        assertThat(trade.takerSide()).isEqualTo(OrderSide.SELL);
        assertThat(trade.externalTradeId()).isEqualTo("12345678");
    }

    @Test
    void shouldParseTradeWithBuyerTaker() {
        String payload =
                """
                {
                  "stream": "ethusdt@trade",
                  "data": {
                    "e": "trade",
                    "E": 1672515782136,
                    "s": "ETHUSDT",
                    "t": 87654321,
                    "p": "1800.25",
                    "q": "1.500",
                    "T": 1672515782130,
                    "m": false,
                    "M": true
                  }
                }
                """;

        boolean result = parser.parseAndDispatch(payload, listener);
        assertThat(result).isTrue();

        ArgumentCaptor<ReferenceTrade> captor = ArgumentCaptor.forClass(ReferenceTrade.class);
        verify(listener).onTrade(captor.capture());

        ReferenceTrade trade = captor.getValue();
        assertThat(trade.symbol()).isEqualTo(Symbol.of("ETH_USDT"));
        assertThat(trade.takerSide()).isEqualTo(OrderSide.BUY);
    }

    @Test
    void shouldParseKlineFrameCorrectly() {
        String payload =
                """
                {
                  "stream": "btcusdt@kline_1m",
                  "data": {
                    "e": "kline",
                    "E": 1672515782136,
                    "s": "BTCUSDT",
                    "k": {
                      "t": 1672515780000,
                      "T": 1672515839999,
                      "s": "BTCUSDT",
                      "i": "1m",
                      "o": "28500.00",
                      "c": "28510.50",
                      "h": "28520.00",
                      "l": "28490.00",
                      "v": "10.5000",
                      "x": true
                    }
                  }
                }
                """;

        boolean result = parser.parseAndDispatch(payload, listener);
        assertThat(result).isTrue();

        ArgumentCaptor<ReferenceCandle> captor = ArgumentCaptor.forClass(ReferenceCandle.class);
        verify(listener).onCandle(captor.capture());

        ReferenceCandle candle = captor.getValue();
        assertThat(candle.symbol()).isEqualTo(Symbol.of("BTC_USDT"));
        assertThat(candle.interval()).isEqualTo(CandleInterval.ONE_MINUTE);
        assertThat(candle.openTime()).isEqualTo(Instant.ofEpochMilli(1672515780000L));
        assertThat(candle.closeTime()).isEqualTo(Instant.ofEpochMilli(1672515839999L));
        assertThat(candle.open()).isEqualTo(new BigDecimal("28500.00"));
        assertThat(candle.close()).isEqualTo(new BigDecimal("28510.50"));
        assertThat(candle.high()).isEqualTo(new BigDecimal("28520.00"));
        assertThat(candle.low()).isEqualTo(new BigDecimal("28490.00"));
        assertThat(candle.volume()).isEqualTo(new BigDecimal("10.5000"));
        assertThat(candle.isClosed()).isTrue();
    }

    @Test
    void shouldParseTickerFrameCorrectly() {
        String payload =
                """
                {
                  "stream": "btcusdt@ticker",
                  "data": {
                    "e": "24hrTicker",
                    "E": 1672515782136,
                    "s": "BTCUSDT",
                    "p": "500.00",
                    "P": "1.75",
                    "h": "29000.00",
                    "l": "28000.00",
                    "c": "28500.00",
                    "v": "1500.00",
                    "q": "42750000.00",
                    "b": "28499.50",
                    "a": "28500.50"
                  }
                }
                """;

        boolean result = parser.parseAndDispatch(payload, listener);
        assertThat(result).isTrue();

        ArgumentCaptor<ReferenceTicker> captor = ArgumentCaptor.forClass(ReferenceTicker.class);
        verify(listener).onTicker(captor.capture());

        ReferenceTicker ticker = captor.getValue();
        assertThat(ticker.symbol()).isEqualTo(Symbol.of("BTC_USDT"));
        assertThat(ticker.lastPrice()).isEqualTo(new BigDecimal("28500.00"));
        assertThat(ticker.priceChange()).isEqualTo(new BigDecimal("500.00"));
        assertThat(ticker.priceChangePercent()).isEqualTo(new BigDecimal("1.75"));
        assertThat(ticker.highPrice()).isEqualTo(new BigDecimal("29000.00"));
        assertThat(ticker.lowPrice()).isEqualTo(new BigDecimal("28000.00"));
        assertThat(ticker.volume()).isEqualTo(new BigDecimal("1500.00"));
        assertThat(ticker.quoteVolume()).isEqualTo(new BigDecimal("42750000.00"));
        assertThat(ticker.bestBid()).isEqualTo(new BigDecimal("28499.50"));
        assertThat(ticker.bestAsk()).isEqualTo(new BigDecimal("28500.50"));
    }

    @Test
    void shouldParseDepthFrameAndInjectSymbolFromStream() {
        String payload =
                """
                {
                  "stream": "btcusdt@depth20@100ms",
                  "data": {
                    "lastUpdateId": 160234850,
                    "bids": [
                      ["28500.10", "1.25"],
                      ["28500.00", "0.50"]
                    ],
                    "asks": [
                      ["28500.20", "0.85"],
                      ["28500.30", "2.00"]
                    ]
                  }
                }
                """;

        boolean result = parser.parseAndDispatch(payload, listener);
        assertThat(result).isTrue();

        ArgumentCaptor<ReferenceOrderBook> captor =
                ArgumentCaptor.forClass(ReferenceOrderBook.class);
        verify(listener).onOrderBook(captor.capture());

        ReferenceOrderBook orderBook = captor.getValue();
        assertThat(orderBook.symbol()).isEqualTo(Symbol.of("BTC_USDT"));
        assertThat(orderBook.lastUpdateId()).isEqualTo(160234850L);
        assertThat(orderBook.bids()).hasSize(2);
        assertThat(orderBook.bids().get(0).price()).isEqualTo(new BigDecimal("28500.10"));
        assertThat(orderBook.bids().get(0).quantity()).isEqualTo(new BigDecimal("1.25"));
        assertThat(orderBook.asks()).hasSize(2);
        assertThat(orderBook.asks().get(0).price()).isEqualTo(new BigDecimal("28500.20"));
        assertThat(orderBook.asks().get(0).quantity()).isEqualTo(new BigDecimal("0.85"));
    }

    @Test
    void shouldIgnoreUnconfiguredSymbol() {
        String payload =
                """
                {
                  "stream": "dogeusdt@trade",
                  "data": {
                    "e": "trade",
                    "E": 1672515782136,
                    "s": "DOGEUSDT",
                    "t": 111111,
                    "p": "0.10",
                    "q": "100.0",
                    "T": 1672515782130,
                    "m": true,
                    "M": true
                  }
                }
                """;

        boolean result = parser.parseAndDispatch(payload, listener);
        assertThat(result).isFalse();

        verify(listener, never()).onTrade(any());
    }

    @Test
    void shouldHandleControlFrameGracefully() {
        String payload = "{\"result\":null,\"id\":1}";
        boolean result = parser.parseAndDispatch(payload, listener);
        assertThat(result).isFalse();
        verify(listener, never()).onTrade(any());
    }

    @Test
    void shouldHandleErrorFrameAndIncrementMetric() {
        String payload = "{\"error\":{\"code\":-1121,\"msg\":\"Invalid symbol\"}}";
        boolean result = parser.parseAndDispatch(payload, listener);
        assertThat(result).isFalse();
        verify(listener, never()).onTrade(any());

        double errorCount = meterRegistry.get("marketdata.binance.parse.errors").counter().count();
        assertThat(errorCount).isEqualTo(1.0);
    }

    @Test
    void shouldHandleMalformedJsonAndIncrementMetric() {
        boolean result = parser.parseAndDispatch("{invalid json", listener);
        assertThat(result).isFalse();
        verify(listener, never()).onTrade(any());

        double errorCount = meterRegistry.get("marketdata.binance.parse.errors").counter().count();
        assertThat(errorCount).isEqualTo(1.0);
    }

    @Test
    void shouldHandleNullOrEmptyPayloadGracefully() {
        assertThat(parser.parseAndDispatch(null, listener)).isFalse();
        assertThat(parser.parseAndDispatch("", listener)).isFalse();
        assertThat(parser.parseAndDispatch("   ", listener)).isFalse();
        verify(listener, never()).onTrade(any());
    }

    @Test
    void shouldValidateFrameCorrectly() {
        String validTrade = "{\"stream\":\"btcusdt@trade\",\"data\":{\"t\":1}}";
        String unconfiguredSymbol = "{\"stream\":\"dogeusdt@trade\",\"data\":{\"t\":1}}";
        String invalidStream = "{\"stream\":\"invalid\",\"data\":{\"t\":1}}";
        String errorFrame = "{\"error\":{\"code\":-1121}}";

        assertThat(parser.isValidFrame(validTrade)).isTrue();
        assertThat(parser.isValidFrame(unconfiguredSymbol)).isFalse();
        assertThat(parser.isValidFrame(invalidStream)).isFalse();
        assertThat(parser.isValidFrame(errorFrame)).isFalse();
        assertThat(parser.isValidFrame(null)).isFalse();
        assertThat(parser.isValidFrame("")).isFalse();
        assertThat(parser.isValidFrame("{invalid")).isFalse();
    }

    @Test
    void shouldInstantiateWithConvenienceConstructor() {
        BinanceStreamParser convenienceParser =
                new BinanceStreamParser(new ObjectMapper(), properties);
        convenienceParser.logConfiguredSymbols();
        assertThat(convenienceParser.isValidFrame("{\"stream\":\"btcusdt@trade\",\"data\":{}}"))
                .isTrue();
    }

    @Test
    void shouldHandleMissingKlineDetail() {
        String payload =
                """
                {
                  "stream": "btcusdt@kline_1m",
                  "data": {
                    "e": "kline",
                    "E": 1672515782136,
                    "s": "BTCUSDT"
                  }
                }
                """;
        boolean result = parser.parseAndDispatch(payload, listener);
        assertThat(result).isFalse();
        verify(listener, never()).onCandle(any());
    }

    @Test
    void shouldHandleUnsupportedKlineInterval() {
        String payload =
                """
                {
                  "stream": "btcusdt@kline_3m",
                  "data": {
                    "e": "kline",
                    "E": 1672515782136,
                    "s": "BTCUSDT",
                    "k": {
                      "t": 1672515780000,
                      "T": 1672515839999,
                      "s": "BTCUSDT",
                      "i": "3m",
                      "o": "28500.00",
                      "c": "28510.50",
                      "h": "28520.00",
                      "l": "28490.00",
                      "v": "10.5000",
                      "x": true
                    }
                  }
                }
                """;
        boolean result = parser.parseAndDispatch(payload, listener);
        assertThat(result).isFalse();
        verify(listener, never()).onCandle(any());
    }

    @Test
    void shouldHandleEmptyDepthBidsAndAsks() {
        String payload =
                """
                {
                  "stream": "btcusdt@depth20@100ms",
                  "data": {
                    "lastUpdateId": 160234850,
                    "bids": [],
                    "asks": null
                  }
                }
                """;
        boolean result = parser.parseAndDispatch(payload, listener);
        assertThat(result).isTrue();
        verify(listener).onOrderBook(any());
    }

    @Test
    void shouldHandleStreamWithoutAtSymbol() {
        String payload = "{\"stream\":\"invalidstream\",\"data\":{}}";
        boolean result = parser.parseAndDispatch(payload, listener);
        assertThat(result).isFalse();
    }

    @Test
    void shouldDropTradeWithNegativeOrZeroPrice() {
        String payload =
                """
                {
                  "stream": "btcusdt@trade",
                  "data": {
                    "e": "trade",
                    "E": 1672515782136,
                    "s": "BTCUSDT",
                    "t": 12345678,
                    "p": "-100.00",
                    "q": "0.01500",
                    "T": 1672515782130,
                    "m": true,
                    "M": true
                  }
                }
                """;

        boolean result = parser.parseAndDispatch(payload, listener);
        assertThat(result).isFalse();
        verify(listener, never()).onTrade(any());
        assertThat(meterRegistry.get("marketdata.binance.parse.errors").counter().count())
                .isEqualTo(1.0);
    }

    @Test
    void shouldDropTradeWithFarFutureTimestamp() {
        long farFuture = System.currentTimeMillis() + 600_000L; // +10 minutes
        String payload =
                """
                {
                  "stream": "btcusdt@trade",
                  "data": {
                    "e": "trade",
                    "E": TIMESTAMP_PLACEHOLDER,
                    "s": "BTCUSDT",
                    "t": 12345678,
                    "p": "65000.00",
                    "q": "0.01500",
                    "T": TIMESTAMP_PLACEHOLDER,
                    "m": true,
                    "M": true
                  }
                }
                """
                        .replace("TIMESTAMP_PLACEHOLDER", String.valueOf(farFuture));

        boolean result = parser.parseAndDispatch(payload, listener);
        assertThat(result).isFalse();
        verify(listener, never()).onTrade(any());
    }

    @Test
    void shouldDropKlineWithNegativePriceOrInvalidTimestamps() {
        String payload =
                """
                {
                  "stream": "btcusdt@kline_1m",
                  "data": {
                    "e": "kline",
                    "E": 1672515782136,
                    "s": "BTCUSDT",
                    "k": {
                      "t": 1672515839999,
                      "T": 1672515780000,
                      "s": "BTCUSDT",
                      "i": "1m",
                      "o": "-28500.00",
                      "c": "28510.50",
                      "h": "28520.00",
                      "l": "28490.00",
                      "v": "10.5000",
                      "x": true
                    }
                  }
                }
                """;

        boolean result = parser.parseAndDispatch(payload, listener);
        assertThat(result).isFalse();
        verify(listener, never()).onCandle(any());
    }

    @Test
    void shouldDropTickerWithNegativePriceOrInvalidHighLow() {
        String payload =
                """
                {
                  "stream": "btcusdt@ticker",
                  "data": {
                    "e": "24hrTicker",
                    "E": 1672515782136,
                    "s": "BTCUSDT",
                    "p": "500.00",
                    "P": "1.75",
                    "h": "28000.00",
                    "l": "29000.00",
                    "c": "-28500.00",
                    "v": "1500.00",
                    "q": "42750000.00",
                    "b": "28499.50",
                    "a": "28500.50"
                  }
                }
                """;

        boolean result = parser.parseAndDispatch(payload, listener);
        assertThat(result).isFalse();
        verify(listener, never()).onTicker(any());
    }

    @Test
    void shouldDropDepthWithNonPositiveLastUpdateId() {
        String payload =
                """
                {
                  "stream": "btcusdt@depth20@100ms",
                  "data": {
                    "lastUpdateId": 0,
                    "bids": [["28000.00", "1.0"]],
                    "asks": [["28010.00", "1.0"]]
                  }
                }
                """;

        boolean result = parser.parseAndDispatch(payload, listener);
        assertThat(result).isFalse();
        verify(listener, never()).onOrderBook(any());
    }

    @Test
    void shouldSkipInvalidPriceLevelsInDepth() {
        String payload =
                """
                {
                  "stream": "btcusdt@depth20@100ms",
                  "data": {
                    "lastUpdateId": 99999,
                    "bids": [["-28000.00", "1.0"], ["invalid", "1.0"], ["28000.00", "2.0"]],
                    "asks": [["28010.00", "1.0"]]
                  }
                }
                """;

        boolean result = parser.parseAndDispatch(payload, listener);
        assertThat(result).isTrue();

        ArgumentCaptor<ReferenceOrderBook> captor =
                ArgumentCaptor.forClass(ReferenceOrderBook.class);
        verify(listener).onOrderBook(captor.capture());
        ReferenceOrderBook book = captor.getValue();
        // Negative and unparseable levels are filtered out, leaving only the 1 valid bid
        assertThat(book.bids()).hasSize(1);
        assertThat(book.bids().get(0).price()).isEqualByComparingTo("28000.00");
    }
}
