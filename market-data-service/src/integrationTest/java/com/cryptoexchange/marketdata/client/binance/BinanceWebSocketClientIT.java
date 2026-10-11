package com.cryptoexchange.marketdata.client.binance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.cryptoexchange.common.enums.OrderSide;
import com.cryptoexchange.common.model.Symbol;
import com.cryptoexchange.marketdata.client.binance.config.BinanceProperties;
import com.cryptoexchange.marketdata.client.binance.parser.BinanceStreamParser;
import com.cryptoexchange.marketdata.client.binance.reconnect.BackoffStrategy;
import com.cryptoexchange.marketdata.domain.reference.ReferenceCandle;
import com.cryptoexchange.marketdata.domain.reference.ReferenceOrderBook;
import com.cryptoexchange.marketdata.domain.reference.ReferenceTicker;
import com.cryptoexchange.marketdata.domain.reference.ReferenceTrade;
import com.cryptoexchange.marketdata.port.MarketDataStreamListener;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.math.BigDecimal;
import java.net.http.HttpClient;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import okhttp3.Response;
import okhttp3.WebSocket;
import okhttp3.WebSocketListener;
import okhttp3.internal.ws.RealWebSocket;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class BinanceWebSocketClientIT {

    private MockWebServer mockWebServer;
    private BinanceProperties properties;
    private BinanceStreamParser parser;
    private TestMarketDataStreamListener listener;
    private BinanceWebSocketClient client;

    @BeforeEach
    void setUp() throws IOException {
        mockWebServer = new MockWebServer();
        mockWebServer.start();

        properties = new BinanceProperties();
        properties.setWsBaseUrl(
                "ws://" + mockWebServer.getHostName() + ":" + mockWebServer.getPort());
        properties.setSymbols(List.of("BTC_USDT", "ETH_USDT"));
        properties.setStreams(List.of("trade", "kline_1m", "ticker", "depth20@100ms"));
        properties.getReconnect().setInitialBackoff(Duration.ofMillis(50));
        properties.getReconnect().setMaxBackoff(Duration.ofMillis(200));

        parser = new BinanceStreamParser(new ObjectMapper(), properties);
        listener = new TestMarketDataStreamListener();

        BackoffStrategy backoffStrategy =
                new BackoffStrategy(properties.getReconnect(), bound -> Math.min(50L, bound));

        client =
                new BinanceWebSocketClient(
                        properties,
                        parser,
                        listener,
                        HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build(),
                        backoffStrategy);
    }

    @AfterEach
    void tearDown() {
        if (client != null && client.isRunning()) {
            client.stop();
        }
        if (mockWebServer != null) {
            try {
                mockWebServer.shutdown();
            } catch (Exception ignored) {
            }
        }
    }

    @Test
    void shouldConnectToCombinedStreamAndIngestTradeEvent() throws Exception {
        CountDownLatch tradeReceivedLatch = new CountDownLatch(1);
        listener.setTradeLatch(tradeReceivedLatch);

        String sampleTradeJson =
                """
                {
                  "stream": "btcusdt@trade",
                  "data": {
                    "e": "trade",
                    "E": 1672515782136,
                    "s": "BTCUSDT",
                    "t": 99887766,
                    "p": "65000.50",
                    "q": "0.25000",
                    "T": 1672515782130,
                    "m": true,
                    "M": true
                  }
                }
                """;

        mockWebServer.enqueue(
                new MockResponse()
                        .withWebSocketUpgrade(
                                new WebSocketListener() {
                                    @Override
                                    public void onOpen(WebSocket webSocket, Response response) {
                                        webSocket.send(sampleTradeJson);
                                    }

                                    @Override
                                    public void onClosing(
                                            WebSocket webSocket, int code, String reason) {
                                        webSocket.close(code, reason);
                                    }
                                }));

        client.start();

        boolean received = tradeReceivedLatch.await(5, TimeUnit.SECONDS);
        assertThat(received).isTrue();

        assertThat(listener.receivedTrades).hasSize(1);
        ReferenceTrade trade = listener.receivedTrades.get(0);
        assertThat(trade.symbol()).isEqualTo(Symbol.of("BTC_USDT"));
        assertThat(trade.price()).isEqualTo(new BigDecimal("65000.50"));
        assertThat(trade.quantity()).isEqualTo(new BigDecimal("0.25000"));
        assertThat(trade.takerSide()).isEqualTo(OrderSide.SELL);
        assertThat(trade.externalTradeId()).isEqualTo("99887766");
    }

    @Test
    void shouldIngestKlineAndDepthEvents() throws Exception {
        CountDownLatch klineLatch = new CountDownLatch(1);
        CountDownLatch depthLatch = new CountDownLatch(1);
        listener.setKlineLatch(klineLatch);
        listener.setDepthLatch(depthLatch);

        String sampleKlineJson =
                """
                {
                  "stream": "ethusdt@kline_1m",
                  "data": {
                    "e": "kline",
                    "E": 1672515782136,
                    "s": "ETHUSDT",
                    "k": {
                      "t": 1672515780000,
                      "T": 1672515839999,
                      "s": "ETHUSDT",
                      "i": "1m",
                      "o": "3400.00",
                      "c": "3410.50",
                      "h": "3420.00",
                      "l": "3395.00",
                      "v": "100.5",
                      "x": false
                    }
                  }
                }
                """;

        String sampleDepthJson =
                """
                {
                  "stream": "btcusdt@depth20@100ms",
                  "data": {
                    "lastUpdateId": 55443322,
                    "bids": [["65000.00", "1.50"]],
                    "asks": [["65000.10", "2.00"]]
                  }
                }
                """;

        mockWebServer.enqueue(
                new MockResponse()
                        .withWebSocketUpgrade(
                                new WebSocketListener() {
                                    @Override
                                    public void onOpen(WebSocket webSocket, Response response) {
                                        webSocket.send(sampleKlineJson);
                                        webSocket.send(sampleDepthJson);
                                    }

                                    @Override
                                    public void onClosing(
                                            WebSocket webSocket, int code, String reason) {
                                        webSocket.close(code, reason);
                                    }
                                }));

        client.start();

        assertThat(klineLatch.await(5, TimeUnit.SECONDS)).isTrue();
        assertThat(depthLatch.await(5, TimeUnit.SECONDS)).isTrue();

        assertThat(listener.receivedCandles).hasSize(1);
        ReferenceCandle candle = listener.receivedCandles.get(0);
        assertThat(candle.symbol()).isEqualTo(Symbol.of("ETH_USDT"));
        assertThat(candle.close()).isEqualTo(new BigDecimal("3410.50"));
        assertThat(candle.isClosed()).isFalse();

        assertThat(listener.receivedOrderBooks).hasSize(1);
        ReferenceOrderBook orderBook = listener.receivedOrderBooks.get(0);
        assertThat(orderBook.symbol()).isEqualTo(Symbol.of("BTC_USDT"));
        assertThat(orderBook.lastUpdateId()).isEqualTo(55443322L);
        assertThat(orderBook.bids()).hasSize(1);
        assertThat(orderBook.bids().get(0).price()).isEqualTo(new BigDecimal("65000.00"));
    }

    @Test
    void shouldIngestTickerEvent() throws Exception {
        CountDownLatch tickerLatch = new CountDownLatch(1);
        listener.setTickerLatch(tickerLatch);

        String sampleTickerJson =
                """
                {
                  "stream": "btcusdt@ticker",
                  "data": {
                    "e": "24hrTicker",
                    "E": 1672515782136,
                    "s": "BTCUSDT",
                    "p": "500.00",
                    "P": "0.77",
                    "w": "65100.00",
                    "x": "64500.00",
                    "c": "65000.00",
                    "Q": "10.00",
                    "b": "64999.00",
                    "B": "5.00",
                    "a": "65001.00",
                    "A": "4.00",
                    "o": "64500.00",
                    "h": "65500.00",
                    "l": "64000.00",
                    "v": "1000.00",
                    "q": "65000000.00",
                    "O": 1672429382130,
                    "C": 1672515782130,
                    "F": 100,
                    "L": 200,
                    "n": 101
                  }
                }
                """;

        mockWebServer.enqueue(
                new MockResponse()
                        .withWebSocketUpgrade(
                                new WebSocketListener() {
                                    @Override
                                    public void onOpen(WebSocket webSocket, Response response) {
                                        webSocket.send(sampleTickerJson);
                                    }

                                    @Override
                                    public void onClosing(
                                            WebSocket webSocket, int code, String reason) {
                                        webSocket.close(code, reason);
                                    }
                                }));

        client.start();

        assertThat(tickerLatch.await(5, TimeUnit.SECONDS)).isTrue();
        assertThat(listener.receivedTickers).hasSize(1);
        ReferenceTicker ticker = listener.receivedTickers.get(0);
        assertThat(ticker.symbol()).isEqualTo(Symbol.of("BTC_USDT"));
        assertThat(ticker.lastPrice()).isEqualTo(new BigDecimal("65000.00"));
        assertThat(ticker.highPrice()).isEqualTo(new BigDecimal("65500.00"));
        assertThat(ticker.lowPrice()).isEqualTo(new BigDecimal("64000.00"));
        assertThat(ticker.volume()).isEqualTo(new BigDecimal("1000.00"));
        assertThat(ticker.bestBid()).isEqualTo(new BigDecimal("64999.00"));
        assertThat(ticker.bestAsk()).isEqualTo(new BigDecimal("65001.00"));
    }

    @Test
    void shouldReconnectWhenServerClosesConnection() throws Exception {
        CountDownLatch firstConnectLatch = new CountDownLatch(1);
        CountDownLatch reconnectLatch = new CountDownLatch(1);

        AtomicReference<WebSocket> firstSocketRef = new AtomicReference<>();

        // First connection: server accepts, then closes after sending a message
        mockWebServer.enqueue(
                new MockResponse()
                        .withWebSocketUpgrade(
                                new WebSocketListener() {
                                    @Override
                                    public void onOpen(WebSocket webSocket, Response response) {
                                        firstSocketRef.set(webSocket);
                                        firstConnectLatch.countDown();
                                    }
                                }));

        // Second connection (reconnect): server accepts
        mockWebServer.enqueue(
                new MockResponse()
                        .withWebSocketUpgrade(
                                new WebSocketListener() {
                                    @Override
                                    public void onOpen(WebSocket webSocket, Response response) {
                                        reconnectLatch.countDown();
                                    }
                                }));

        client.start();

        assertThat(firstConnectLatch.await(5, TimeUnit.SECONDS)).isTrue();

        // Abruptly close first connection from server side
        firstSocketRef.get().close(1001, "Server rebooting");

        // Verify client detects disconnect and reconnects successfully to second response
        assertThat(reconnectLatch.await(5, TimeUnit.SECONDS)).isTrue();
    }

    @Test
    void shouldPerformProactiveRolloverCleanly() throws Exception {
        // Set short rollover interval to trigger proactively
        properties.setRolloverInterval(Duration.ofMillis(300));

        CountDownLatch firstConnectLatch = new CountDownLatch(1);
        CountDownLatch rolloverConnectLatch = new CountDownLatch(1);
        CountDownLatch firstSocketClosedLatch = new CountDownLatch(1);
        CountDownLatch rolloverMessageLatch = new CountDownLatch(1);
        listener.setTradeLatch(rolloverMessageLatch);

        AtomicReference<String> closeReasonRef = new AtomicReference<>();
        AtomicReference<Integer> closeCodeRef = new AtomicReference<>();

        String probeTradeJson =
                """
                {
                  "stream": "btcusdt@trade",
                  "data": {
                    "e": "trade",
                    "E": 1672515782138,
                    "s": "BTCUSDT",
                    "t": 11112222,
                    "p": "67000.00",
                    "q": "0.10000",
                    "T": 1672515782130,
                    "m": false,
                    "M": true
                  }
                }
                """;

        String rolloverTradeJson =
                """
                {
                  "stream": "btcusdt@trade",
                  "data": {
                    "e": "trade",
                    "E": 1672515782140,
                    "s": "BTCUSDT",
                    "t": 88776655,
                    "p": "68000.00",
                    "q": "0.10000",
                    "T": 1672515782135,
                    "m": false,
                    "M": true
                  }
                }
                """;

        // Enqueue first connection (primary socket)
        mockWebServer.enqueue(
                new MockResponse()
                        .withWebSocketUpgrade(
                                new WebSocketListener() {
                                    @Override
                                    public void onOpen(WebSocket webSocket, Response response) {
                                        firstConnectLatch.countDown();
                                    }

                                    @Override
                                    public void onClosing(
                                            WebSocket webSocket, int code, String reason) {
                                        closeCodeRef.set(code);
                                        closeReasonRef.set(reason);
                                        firstSocketClosedLatch.countDown();
                                        webSocket.close(code, reason);
                                    }
                                }));

        // Enqueue second connection (rollover candidate socket)
        mockWebServer.enqueue(
                new MockResponse()
                        .withWebSocketUpgrade(
                                new WebSocketListener() {
                                    @Override
                                    public void onOpen(WebSocket webSocket, Response response) {
                                        rolloverConnectLatch.countDown();
                                        // 1. Send probe frame to verify new connection and trigger
                                        // cutover
                                        webSocket.send(probeTradeJson);
                                        // 2. Send active stream frame on the new connection
                                        webSocket.send(rolloverTradeJson);
                                    }

                                    @Override
                                    public void onClosing(
                                            WebSocket webSocket, int code, String reason) {
                                        webSocket.close(code, reason);
                                    }
                                }));

        client.start();

        // 1. Initial connection established
        assertThat(firstConnectLatch.await(5, TimeUnit.SECONDS)).isTrue();

        // 2. Rollover connection established
        assertThat(rolloverConnectLatch.await(5, TimeUnit.SECONDS)).isTrue();

        // 3. Trade message on rollover connection parsed and received
        assertThat(rolloverMessageLatch.await(5, TimeUnit.SECONDS)).isTrue();
        assertThat(listener.receivedTrades).hasSize(1);
        ReferenceTrade trade = listener.receivedTrades.get(0);
        assertThat(trade.externalTradeId()).isEqualTo("88776655");
        assertThat(trade.price()).isEqualTo(new BigDecimal("68000.00"));

        // 4. Old socket was cleanly closed with code 1000 ("Rollover")
        assertThat(firstSocketClosedLatch.await(5, TimeUnit.SECONDS)).isTrue();
        assertThat(closeCodeRef.get()).isEqualTo(1000);
        assertThat(closeReasonRef.get()).isEqualTo("Rollover");
    }

    @Test
    void shouldRespondWithPongWhenServerSendsPing() throws Exception {
        CountDownLatch connectedLatch = new CountDownLatch(1);
        AtomicReference<WebSocket> serverSocketRef = new AtomicReference<>();

        mockWebServer.enqueue(
                new MockResponse()
                        .withWebSocketUpgrade(
                                new WebSocketListener() {
                                    @Override
                                    public void onOpen(WebSocket webSocket, Response response) {
                                        serverSocketRef.set(webSocket);
                                        connectedLatch.countDown();
                                    }
                                }));

        client.start();
        assertThat(connectedLatch.await(5, TimeUnit.SECONDS)).isTrue();
        assertThat(serverSocketRef.get()).isNotNull();

        // Wait until client has fully established the connection and registered active socket
        await().atMost(Duration.ofSeconds(5)).until(() -> client.getActiveSocket() != null);

        WebSocket serverWs = serverSocketRef.get();
        assertThat(serverWs).isInstanceOf(RealWebSocket.class);
        RealWebSocket realWs = (RealWebSocket) serverWs;

        int initialPongCount = realWs.receivedPongCount();
        Instant timestampBefore = client.getLastMessageTime();

        // Server initiates Ping frame and verifies client responds with Pong frame
        await().atMost(Duration.ofSeconds(5))
                .untilAsserted(
                        () -> {
                            if (realWs.sentPingCount() == 0) {
                                realWs.writePingFrame$okhttp();
                            }
                            assertThat(realWs.sentPingCount()).isGreaterThan(0);
                            assertThat(realWs.receivedPongCount()).isGreaterThan(initialPongCount);
                            assertThat(client.getLastMessageTime()).isNotNull();
                            assertThat(client.getLastMessageTime())
                                    .isAfterOrEqualTo(timestampBefore);
                        });
    }

    @Test
    void shouldDropMalformedOrInvalidPayloadWithoutDisconnectingActiveSocket() throws Exception {
        CountDownLatch tradeLatch = new CountDownLatch(1);
        listener.setTradeLatch(tradeLatch);

        String invalidTradeJson =
                """
                {
                  "stream": "btcusdt@trade",
                  "data": {
                    "e": "trade",
                    "E": 1672515782136,
                    "s": "BTCUSDT",
                    "t": 11111111,
                    "p": "-500.00",
                    "q": "0.10000",
                    "T": 1672515782130,
                    "m": true,
                    "M": true
                  }
                }
                """;

        String validTradeJson =
                """
                {
                  "stream": "btcusdt@trade",
                  "data": {
                    "e": "trade",
                    "E": 1672515782136,
                    "s": "BTCUSDT",
                    "t": 22222222,
                    "p": "65000.50",
                    "q": "0.25000",
                    "T": 1672515782130,
                    "m": true,
                    "M": true
                  }
                }
                """;

        mockWebServer.enqueue(
                new MockResponse()
                        .withWebSocketUpgrade(
                                new WebSocketListener() {
                                    @Override
                                    public void onOpen(WebSocket webSocket, Response response) {
                                        // Send invalid frame first, then valid frame
                                        webSocket.send(invalidTradeJson);
                                        webSocket.send(validTradeJson);
                                    }

                                    @Override
                                    public void onClosing(
                                            WebSocket webSocket, int code, String reason) {
                                        webSocket.close(code, reason);
                                    }
                                }));

        client.start();

        assertThat(tradeLatch.await(5, TimeUnit.SECONDS)).isTrue();
        assertThat(listener.receivedTrades).hasSize(1);
        assertThat(listener.receivedTrades.get(0).externalTradeId()).isEqualTo("22222222");
        assertThat(client.isRunning()).isTrue();
        assertThat(client.getActiveSocket()).isNotNull();
    }

    private static class TestMarketDataStreamListener implements MarketDataStreamListener {
        final List<ReferenceTrade> receivedTrades = new CopyOnWriteArrayList<>();
        final List<ReferenceCandle> receivedCandles = new CopyOnWriteArrayList<>();
        final List<ReferenceTicker> receivedTickers = new CopyOnWriteArrayList<>();
        final List<ReferenceOrderBook> receivedOrderBooks = new CopyOnWriteArrayList<>();

        private volatile CountDownLatch tradeLatch;
        private volatile CountDownLatch klineLatch;
        private volatile CountDownLatch depthLatch;
        private volatile CountDownLatch tickerLatch;

        void setTradeLatch(CountDownLatch latch) {
            this.tradeLatch = latch;
        }

        void setKlineLatch(CountDownLatch latch) {
            this.klineLatch = latch;
        }

        void setDepthLatch(CountDownLatch latch) {
            this.depthLatch = latch;
        }

        void setTickerLatch(CountDownLatch latch) {
            this.tickerLatch = latch;
        }

        @Override
        public void onTrade(ReferenceTrade trade) {
            receivedTrades.add(trade);
            if (tradeLatch != null) {
                tradeLatch.countDown();
            }
        }

        @Override
        public void onCandle(ReferenceCandle candle) {
            receivedCandles.add(candle);
            if (klineLatch != null) {
                klineLatch.countDown();
            }
        }

        @Override
        public void onTicker(ReferenceTicker ticker) {
            receivedTickers.add(ticker);
            if (tickerLatch != null) {
                tickerLatch.countDown();
            }
        }

        @Override
        public void onOrderBook(ReferenceOrderBook orderBook) {
            receivedOrderBooks.add(orderBook);
            if (depthLatch != null) {
                depthLatch.countDown();
            }
        }
    }
}
