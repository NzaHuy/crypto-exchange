package com.cryptoexchange.trading;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.cryptoexchange.common.command.PlaceOrderCommand;
import com.cryptoexchange.common.constant.HeaderConstants;
import com.cryptoexchange.common.dto.ReserveBalanceRequest;
import com.cryptoexchange.common.dto.ReserveBalanceResponse;
import com.cryptoexchange.common.enums.OrderSide;
import com.cryptoexchange.common.enums.OrderType;
import com.cryptoexchange.common.enums.TimeInForce;
import com.cryptoexchange.common.model.Symbol;
import com.cryptoexchange.common.response.ApiResponse;
import com.cryptoexchange.trading.engine.EngineLifecycleState;
import com.cryptoexchange.trading.kafka.OrderCommandConsumer;
import com.cryptoexchange.trading.metrics.TradingMetrics;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.io.IOException;
import java.io.OutputStream;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.actuate.observability.AutoConfigureObservability;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

@AutoConfigureMockMvc
@AutoConfigureObservability
@TestPropertySource(
        properties = {
            "trading.kafka.consumer.auto-startup=false",
            "trading.snapshot.enabled=false"
        })
class TradingMetricsIT extends AbstractTradingIT {

    private static HttpServer mockWalletServer;

    @Autowired private MockMvc mockMvc;
    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private StringRedisTemplate stringRedisTemplate;
    @Autowired private MeterRegistry meterRegistry;
    @Autowired private OrderCommandConsumer orderCommandConsumer;
    @Autowired private TradingMetrics tradingMetrics;

    @MockBean private KafkaTemplate<String, Object> kafkaTemplate;

    private UUID testUserId;

    @DynamicPropertySource
    static synchronized void configureWalletServer(DynamicPropertyRegistry registry)
            throws IOException {
        if (mockWalletServer == null) {
            HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            ObjectMapper mapper = new ObjectMapper().findAndRegisterModules();
            server.createContext(
                    "/internal/v1/wallets/reserve",
                    exchange -> {
                        byte[] requestBytes = exchange.getRequestBody().readAllBytes();
                        ReserveBalanceRequest req =
                                mapper.readValue(requestBytes, ReserveBalanceRequest.class);
                        respondSuccess(mapper, exchange, req);
                    });
            server.start();
            mockWalletServer = server;
        }
        int port = mockWalletServer.getAddress().getPort();
        registry.add("trading.wallet-service.base-url", () -> "http://127.0.0.1:" + port);
    }

    @AfterAll
    static synchronized void stopMockWalletServer() {
        if (mockWalletServer != null) {
            mockWalletServer.stop(0);
            mockWalletServer = null;
        }
    }

    @BeforeEach
    void setUp() {
        testUserId = UUID.randomUUID();
        when(kafkaTemplate.send(any(), any(), any()))
                .thenReturn(CompletableFuture.completedFuture(null));
        seedTickerReferencePrice("BTC_USDT", "50000.00", Instant.now().toEpochMilli());
    }

    @AfterEach
    void cleanUp() {
        stringRedisTemplate.delete("ticker:BTC_USDT");
        jdbcTemplate.update(
                "DELETE FROM outbox_events WHERE aggregate_id IN (SELECT id::text FROM orders"
                        + " WHERE user_id = ?)",
                testUserId);
        jdbcTemplate.update("DELETE FROM orders WHERE user_id = ?", testUserId);
    }

    @Test
    @DisplayName(
            "placing an order and matching trades exposes all custom trading metrics at"
                    + " /actuator/prometheus")
    void placeOrderAndMatchExposesCustomMetricsOnPrometheusEndpoint() throws Exception {
        Counter beforeCounter =
                meterRegistry
                        .find(TradingMetrics.METRIC_ORDERS_CREATED)
                        .tag("symbol", "BTC_USDT")
                        .tag("side", "BUY")
                        .tag("type", "LIMIT")
                        .counter();
        double countBefore = beforeCounter != null ? beforeCounter.count() : 0.0;

        // 1. Place order through REST API -> increments trading.orders.created
        String body =
                """
                {
                  "symbol": "BTC_USDT",
                  "side": "BUY",
                  "type": "LIMIT",
                  "quantity": "0.10000",
                  "price": "50000.00"
                }
                """;
        mockMvc.perform(
                        post("/api/v1/trading/orders")
                                .header(HeaderConstants.X_USER_ID, testUserId.toString())
                                .header(HeaderConstants.X_TRACE_ID, "metrics-it-trace-1")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(body))
                .andExpect(status().isCreated());

        Counter afterCounter =
                meterRegistry
                        .find(TradingMetrics.METRIC_ORDERS_CREATED)
                        .tag("symbol", "BTC_USDT")
                        .tag("side", "BUY")
                        .tag("type", "LIMIT")
                        .counter();
        assertThat(afterCounter).isNotNull();
        assertThat(afterCounter.count()).isEqualTo(countBefore + 1.0);

        // 2. Process matching commands in ACTIVE mode -> records trades, volume, duration, depth,
        // spread
        Symbol ethUsdt = Symbol.of("ETH_USDT");
        orderCommandConsumer.setState(EngineLifecycleState.ACTIVE);

        orderCommandConsumer.processCommand(
                placeCommand(ethUsdt, OrderSide.BUY, "2999.00", "1.0"), true);
        orderCommandConsumer.processCommand(
                placeCommand(ethUsdt, OrderSide.SELL, "3001.50", "1.0"), true);
        orderCommandConsumer.processCommand(
                placeCommand(ethUsdt, OrderSide.BUY, "3001.50", "0.5"), true);

        // 3. Scrape /actuator/prometheus and verify all 6 custom metrics
        String prometheusPayload =
                mockMvc.perform(get("/actuator/prometheus"))
                        .andExpect(status().isOk())
                        .andReturn()
                        .getResponse()
                        .getContentAsString();

        assertThat(prometheusPayload)
                .contains("trading_orders_total{")
                .contains("symbol=\"BTC_USDT\"")
                .contains("trading_trades_executed_total{")
                .contains("maker_side=\"SELL\"")
                .contains("symbol=\"ETH_USDT\"")
                .contains("trading_volume_total{")
                .contains("trading_order_matching_duration_seconds_bucket{")
                .contains("result=\"FILLED\"")
                .contains("trading_orderbook_depth{")
                .contains("side=\"BUY\"")
                .contains("side=\"SELL\"")
                .contains("trading_orderbook_spread{");

        tradingMetrics.removeOrderBookMetrics(ethUsdt);
    }

    private static PlaceOrderCommand placeCommand(
            Symbol symbol, OrderSide side, String price, String quantity) {
        return new PlaceOrderCommand(
                UUID.randomUUID(),
                Instant.now(),
                "metrics-it-trace",
                UUID.randomUUID(),
                UUID.randomUUID(),
                null,
                symbol,
                side,
                OrderType.LIMIT,
                new BigDecimal(price),
                new BigDecimal(quantity),
                TimeInForce.GTC,
                null);
    }

    private void seedTickerReferencePrice(String symbol, String lastPrice, long timestampMillis) {
        try {
            String json =
                    objectMapper.writeValueAsString(
                            Map.of(
                                    "symbol", symbol,
                                    "lastPrice", lastPrice,
                                    "timestamp", timestampMillis));
            stringRedisTemplate.opsForValue().set("ticker:" + symbol, json);
        } catch (IOException ex) {
            throw new IllegalStateException("Failed to serialize ticker payload", ex);
        }
    }

    private static void respondSuccess(
            ObjectMapper mapper, HttpExchange exchange, ReserveBalanceRequest req)
            throws IOException {
        ReserveBalanceResponse res =
                new ReserveBalanceResponse(
                        req.userId(),
                        req.orderId(),
                        req.asset(),
                        req.amount(),
                        new BigDecimal("10000.00"));
        byte[] bytes =
                mapper.writeValueAsString(ApiResponse.ok(res)).getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", MediaType.APPLICATION_JSON_VALUE);
        exchange.sendResponseHeaders(200, bytes.length);
        try (OutputStream os = exchange.getResponseBody()) {
            os.write(bytes);
        }
    }
}
