package com.cryptoexchange.marketdata.seeder.client;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.cryptoexchange.common.model.Symbol;
import com.cryptoexchange.marketdata.client.binance.config.BinanceProperties;
import com.cryptoexchange.marketdata.seeder.dto.BinanceHistoricalKline;
import com.cryptoexchange.marketdata.seeder.parser.BinanceKlineParser;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.net.http.HttpClient;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.RecordedRequest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class BinanceRestClientTest {

    private MockWebServer server;
    private BinanceProperties properties;
    private BinanceKlineParser parser;
    private BinanceRestClient client;

    @BeforeEach
    void setUp() throws IOException {
        server = new MockWebServer();
        server.start();

        properties = new BinanceProperties();
        properties.setRestBaseUrl(server.url("/").toString());
        BinanceProperties.SeedProperties seed = new BinanceProperties.SeedProperties();
        seed.setPacingDelay(Duration.ZERO); // No sleep delay during tests
        seed.setRateLimitWeightThreshold(5000);
        properties.setSeed(seed);

        parser = new BinanceKlineParser(new ObjectMapper());
        client = new BinanceRestClient(properties, parser, HttpClient.newHttpClient());
    }

    @AfterEach
    void tearDown() throws IOException {
        server.shutdown();
    }

    @Test
    @DisplayName("Should successfully fetch and parse klines from Binance REST endpoint")
    void shouldFetchAndParseKlines() throws InterruptedException {
        String json =
                """
                [
                  [
                    1700000000000,
                    "36000.50",
                    "36200.00",
                    "35900.00",
                    "36150.75",
                    "12.34567800",
                    1700000059999,
                    "445678.12345678",
                    152,
                    "6.00000000",
                    "216000.00000000",
                    "0"
                  ]
                ]
                """;

        server.enqueue(
                new MockResponse()
                        .setResponseCode(200)
                        .setHeader("Content-Type", "application/json")
                        .setHeader("x-mbx-used-weight-1m", "42")
                        .setBody(json));

        Instant start = Instant.ofEpochMilli(1700000000000L);
        Instant end = Instant.ofEpochMilli(1700000059999L);
        List<BinanceHistoricalKline> klines =
                client.fetchKlines(Symbol.of("BTC_USDT"), start, end, 500);

        assertThat(klines).hasSize(1);
        assertThat(klines.get(0).openPrice()).isEqualByComparingTo("36000.50");

        RecordedRequest request = server.takeRequest();
        assertThat(request.getMethod()).isEqualTo("GET");
        assertThat(request.getPath())
                .isEqualTo(
                        "/api/v3/klines?symbol=BTCUSDT&interval=1m&startTime=1700000000000&endTime=1700000059999&limit=500");
    }

    @Test
    @DisplayName("Should retry and succeed after receiving 429 Too Many Requests response")
    void shouldRetryAndSucceedAfter429RateLimit() {
        server.enqueue(
                new MockResponse()
                        .setResponseCode(429)
                        .setHeader("retry-after", "0")
                        .setBody("{\"code\":-1003,\"msg\":\"Too many requests\"}"));
        server.enqueue(
                new MockResponse()
                        .setResponseCode(200)
                        .setHeader("Content-Type", "application/json")
                        .setBody("[]"));

        Instant start = Instant.ofEpochMilli(1700000000000L);
        Instant end = Instant.ofEpochMilli(1700000059999L);

        List<BinanceHistoricalKline> klines =
                client.fetchKlines(Symbol.of("BTC_USDT"), start, end, 100);
        assertThat(klines).isEmpty();
    }

    @Test
    @DisplayName("Should exhaust retries when receiving repeated 429 responses")
    void shouldExhaustRetriesOnRepeated429() {
        server.enqueue(
                new MockResponse()
                        .setResponseCode(429)
                        .setHeader("retry-after", "0")
                        .setBody("{\"code\":-1003,\"msg\":\"Too many requests\"}"));
        server.enqueue(
                new MockResponse()
                        .setResponseCode(429)
                        .setHeader("retry-after", "0")
                        .setBody("{\"code\":-1003,\"msg\":\"Too many requests\"}"));
        server.enqueue(
                new MockResponse()
                        .setResponseCode(429)
                        .setHeader("retry-after", "0")
                        .setBody("{\"code\":-1003,\"msg\":\"Too many requests\"}"));

        Instant start = Instant.ofEpochMilli(1700000000000L);
        Instant end = Instant.ofEpochMilli(1700000059999L);

        assertThatThrownBy(() -> client.fetchKlines(Symbol.of("BTC_USDT"), start, end, 100))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("retries exhausted");
    }

    @Test
    @DisplayName("Should handle 418 IP Ban response")
    void shouldHandle418IpBan() {
        server.enqueue(
                new MockResponse()
                        .setResponseCode(418)
                        .setBody("{\"code\":-1003,\"msg\":\"IP banned\"}"));

        Instant start = Instant.ofEpochMilli(1700000000000L);
        Instant end = Instant.ofEpochMilli(1700000059999L);

        assertThatThrownBy(() -> client.fetchKlines(Symbol.of("BTC_USDT"), start, end, 100))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Binance IP ban 418 encountered");
    }

    @Test
    @DisplayName("Should retry and succeed after receiving 500 Internal Server Error")
    void shouldRetryAndSucceedAfter500ServerError() {
        server.enqueue(new MockResponse().setResponseCode(500).setBody("Internal Server Error"));
        server.enqueue(
                new MockResponse()
                        .setResponseCode(200)
                        .setHeader("Content-Type", "application/json")
                        .setBody("[]"));

        Instant start = Instant.ofEpochMilli(1700000000000L);
        Instant end = Instant.ofEpochMilli(1700000059999L);

        List<BinanceHistoricalKline> klines =
                client.fetchKlines(Symbol.of("BTC_USDT"), start, end, 100);
        assertThat(klines).isEmpty();
    }

    @Test
    @DisplayName("Should exhaust retries when receiving repeated 500 responses")
    void shouldExhaustRetriesOnRepeated500() {
        server.enqueue(new MockResponse().setResponseCode(500).setBody("Internal Server Error"));
        server.enqueue(new MockResponse().setResponseCode(500).setBody("Internal Server Error"));
        server.enqueue(new MockResponse().setResponseCode(500).setBody("Internal Server Error"));

        Instant start = Instant.ofEpochMilli(1700000000000L);
        Instant end = Instant.ofEpochMilli(1700000059999L);

        assertThatThrownBy(() -> client.fetchKlines(Symbol.of("BTC_USDT"), start, end, 100))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Binance REST API server error HTTP 500");
    }

    @Test
    @DisplayName("Should ignore unparseable used-weight header gracefully")
    void shouldIgnoreUnparseableWeightHeader() {
        server.enqueue(
                new MockResponse()
                        .setResponseCode(200)
                        .setHeader("x-mbx-used-weight-1m", "not-a-number")
                        .setBody("[]"));

        Instant start = Instant.ofEpochMilli(1700000000000L);
        Instant end = Instant.ofEpochMilli(1700000059999L);

        List<BinanceHistoricalKline> klines =
                client.fetchKlines(Symbol.of("BTC_USDT"), start, end, 100);
        assertThat(klines).isEmpty();
    }

    @Test
    @DisplayName("Should handle 429 response with unparseable retry-after header")
    void shouldHandle429WithInvalidRetryAfter() {
        server.enqueue(
                new MockResponse()
                        .setResponseCode(429)
                        .setHeader("retry-after", "invalid-seconds")
                        .setBody("{\"code\":-1003}"));

        Instant start = Instant.ofEpochMilli(1700000000000L);
        Instant end = Instant.ofEpochMilli(1700000059999L);

        try {
            Thread.currentThread().interrupt();
            assertThatThrownBy(() -> client.fetchKlines(Symbol.of("BTC_USDT"), start, end, 100))
                    .isInstanceOf(IllegalStateException.class);
        } finally {
            Thread.interrupted();
        }
    }

    @Test
    @DisplayName("Should apply pacing delay when configured")
    void shouldApplyPacingDelay() {
        BinanceProperties.SeedProperties seed = properties.getSeed();
        seed.setPacingDelay(Duration.ofMillis(10));
        properties.setSeed(seed);

        server.enqueue(new MockResponse().setResponseCode(200).setBody("[]"));

        Instant start = Instant.ofEpochMilli(1700000000000L);
        Instant end = Instant.ofEpochMilli(1700000059999L);

        List<BinanceHistoricalKline> klines =
                client.fetchKlines(Symbol.of("BTC_USDT"), start, end, 100);
        assertThat(klines).isEmpty();
    }
}
