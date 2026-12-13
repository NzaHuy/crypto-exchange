package com.cryptoexchange.trading;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.cryptoexchange.common.command.OrderCommand;
import com.cryptoexchange.common.command.PlaceOrderCommand;
import com.cryptoexchange.common.constant.HeaderConstants;
import com.cryptoexchange.common.constant.KafkaTopicConstants;
import com.cryptoexchange.common.dto.ReserveBalanceRequest;
import com.cryptoexchange.common.dto.ReserveBalanceResponse;
import com.cryptoexchange.common.enums.ErrorCode;
import com.cryptoexchange.common.response.ApiErrorResponse;
import com.cryptoexchange.common.response.ApiResponse;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

@AutoConfigureMockMvc
class OrderPlacementIT extends AbstractTradingIT {

    private static HttpServer mockWalletServer;
    private static final List<ReserveBalanceRequest> capturedWalletRequests =
            new CopyOnWriteArrayList<>();
    private static final AtomicReference<WalletResponder> walletResponder = new AtomicReference<>();

    @Autowired private MockMvc mockMvc;
    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private StringRedisTemplate stringRedisTemplate;

    private UUID testUserId;

    @FunctionalInterface
    interface WalletResponder {
        void handle(HttpExchange exchange, ReserveBalanceRequest request) throws IOException;
    }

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
                        capturedWalletRequests.add(req);
                        WalletResponder responder = walletResponder.get();
                        responder.handle(exchange, req);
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
        capturedWalletRequests.clear();
        walletResponder.set(this::respondSuccess);
        seedTickerReferencePrice("BTC_USDT", "50000.00", Instant.now().toEpochMilli());
    }

    @AfterEach
    void cleanUpDatabase() {
        stringRedisTemplate.delete("ticker:BTC_USDT");
        jdbcTemplate.update(
                "DELETE FROM outbox_events WHERE aggregate_id IN (SELECT id::text FROM orders"
                        + " WHERE user_id = ?)",
                testUserId);
        jdbcTemplate.update("DELETE FROM orders WHERE user_id = ?", testUserId);
    }

    @Test
    @DisplayName(
            "POST /api/v1/trading/orders reserves funds, persists PENDING_NEW order, and writes"
                    + " PLACE_ORDER outbox event atomically")
    void shouldPlaceOrderReserveFundsAndPersistOutboxAtomically() throws Exception {
        String body =
                """
                {
                  "symbol": "btc-usdt",
                  "side": "BUY",
                  "type": "LIMIT",
                  "quantity": "0.10000",
                  "price": "50000.00",
                  "clientOrderId": "it-order-1"
                }
                """;

        MvcResult result =
                mockMvc.perform(
                                post("/api/v1/trading/orders")
                                        .header(HeaderConstants.X_USER_ID, testUserId.toString())
                                        .header(HeaderConstants.X_TRACE_ID, "it-trace-1")
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(body))
                        .andExpect(status().isCreated())
                        .andExpect(jsonPath("$.data.symbol").value("BTC_USDT"))
                        .andExpect(jsonPath("$.data.side").value("BUY"))
                        .andExpect(jsonPath("$.data.type").value("LIMIT"))
                        .andExpect(jsonPath("$.data.timeInForce").value("GTC"))
                        .andExpect(jsonPath("$.data.status").value("PENDING_NEW"))
                        .andExpect(jsonPath("$.data.clientOrderId").value("it-order-1"))
                        .andReturn();

        String orderId =
                objectMapper
                        .readTree(result.getResponse().getContentAsString())
                        .path("data")
                        .path("id")
                        .asText();

        assertThat(capturedWalletRequests).hasSize(1);
        ReserveBalanceRequest walletReq = capturedWalletRequests.get(0);
        assertThat(walletReq.userId()).isEqualTo(testUserId);
        assertThat(walletReq.orderId().toString()).isEqualTo(orderId);
        assertThat(walletReq.asset().code()).isEqualTo("USDT");
        assertThat(walletReq.amount()).isEqualByComparingTo("5000.00");

        Map<String, Object> orderRow =
                jdbcTemplate.queryForMap(
                        "SELECT symbol, status, client_order_id FROM orders WHERE id = ?",
                        UUID.fromString(orderId));
        assertThat(orderRow.get("symbol")).isEqualTo("BTC_USDT");
        assertThat(orderRow.get("status")).isEqualTo("PENDING_NEW");
        assertThat(orderRow.get("client_order_id")).isEqualTo("it-order-1");

        Map<String, Object> outboxRow =
                jdbcTemplate.queryForMap(
                        "SELECT aggregate_type, event_type, topic, partition_key, status,"
                                + " payload::text AS payload_text FROM outbox_events WHERE"
                                + " aggregate_id = ?",
                        orderId);
        assertThat(outboxRow.get("aggregate_type")).isEqualTo("ORDER");
        assertThat(outboxRow.get("event_type")).isEqualTo("PLACE_ORDER");
        assertThat(outboxRow.get("topic")).isEqualTo(KafkaTopicConstants.ORDER_COMMANDS);
        assertThat(outboxRow.get("partition_key")).isEqualTo("BTC_USDT");
        assertThat(outboxRow.get("status")).isEqualTo("PENDING");

        OrderCommand command =
                objectMapper.readValue((String) outboxRow.get("payload_text"), OrderCommand.class);
        assertThat(command).isInstanceOf(PlaceOrderCommand.class);
        assertThat(command.orderId().toString()).isEqualTo(orderId);
        assertThat(command.traceId()).isEqualTo("it-trace-1");
    }

    @Test
    @DisplayName("Duplicate clientOrderId returns 409 for same user and 201 for another user")
    void shouldEnforceClientOrderIdUniquenessPerUser() throws Exception {
        String body =
                """
                {
                  "symbol": "BTC_USDT",
                  "side": "SELL",
                  "type": "LIMIT",
                  "quantity": "0.01000",
                  "price": "52000.00",
                  "clientOrderId": "shared-client-id"
                }
                """;

        mockMvc.perform(
                        post("/orders")
                                .header(HeaderConstants.X_USER_ID, testUserId.toString())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(body))
                .andExpect(status().isCreated());

        // Same user -> 409 Conflict without calling Wallet again
        mockMvc.perform(
                        post("/orders")
                                .header(HeaderConstants.X_USER_ID, testUserId.toString())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(body))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("DUPLICATE_RESOURCE"));

        assertThat(capturedWalletRequests).hasSize(1);

        // Different user -> 201 Created
        UUID otherUser = UUID.randomUUID();
        try {
            mockMvc.perform(
                            post("/orders")
                                    .header(HeaderConstants.X_USER_ID, otherUser.toString())
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content(body))
                    .andExpect(status().isCreated());
            assertThat(capturedWalletRequests).hasSize(2);
        } finally {
            jdbcTemplate.update(
                    "DELETE FROM outbox_events WHERE aggregate_id IN (SELECT id::text FROM orders"
                            + " WHERE user_id = ?)",
                    otherUser);
            jdbcTemplate.update("DELETE FROM orders WHERE user_id = ?", otherUser);
        }
    }

    @Test
    @DisplayName("Insufficient balance from Wallet returns 400 and persists nothing in DB")
    void shouldReturn400OnInsufficientBalanceWithoutWritingDb() throws Exception {
        walletResponder.set(
                (exchange, req) -> {
                    ApiErrorResponse err =
                            ApiErrorResponse.of(
                                    400,
                                    ErrorCode.INSUFFICIENT_BALANCE.name(),
                                    "Insufficient available balance for USDT",
                                    "/internal/v1/wallets/reserve",
                                    "trace-wallet");
                    writeJson(exchange, 400, err);
                });

        String body =
                """
                {
                  "symbol": "BTC_USDT",
                  "side": "BUY",
                  "type": "LIMIT",
                  "quantity": "1.00000",
                  "price": "50000.00"
                }
                """;

        mockMvc.perform(
                        post("/orders")
                                .header(HeaderConstants.X_USER_ID, testUserId.toString())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(body))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INSUFFICIENT_BALANCE"));

        Integer count =
                jdbcTemplate.queryForObject(
                        "SELECT COUNT(*) FROM orders WHERE user_id = ?", Integer.class, testUserId);
        assertThat(count).isZero();
    }

    @Test
    @DisplayName("Wallet 500 error maps to 503 SERVICE_UNAVAILABLE and persists nothing in DB")
    void shouldReturn503WhenWalletFails() throws Exception {
        walletResponder.set((exchange, req) -> writeJson(exchange, 500, Map.of("error", "boom")));

        String body =
                """
                {
                  "symbol": "BTC_USDT",
                  "side": "BUY",
                  "type": "LIMIT",
                  "quantity": "0.01000",
                  "price": "50000.00"
                }
                """;

        mockMvc.perform(
                        post("/orders")
                                .header(HeaderConstants.X_USER_ID, testUserId.toString())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(body))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("SERVICE_UNAVAILABLE"));

        Integer count =
                jdbcTemplate.queryForObject(
                        "SELECT COUNT(*) FROM orders WHERE user_id = ?", Integer.class, testUserId);
        assertThat(count).isZero();
    }

    @Test
    @DisplayName("Missing X-User-Id header returns 401 UNAUTHORIZED")
    void shouldRejectUnauthenticatedOrderRequest() throws Exception {
        mockMvc.perform(
                        post("/api/v1/trading/orders")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHORIZED"));
    }

    @Test
    @DisplayName(
            "POST /orders rejects LIMIT order at +15% deviation with 400 CIRCUIT_BREAKER_TRIGGERED")
    void shouldRejectLimitOrderAtPlus15PercentDeviation() throws Exception {
        String body =
                """
                {
                  "symbol": "BTC_USDT",
                  "side": "BUY",
                  "type": "LIMIT",
                  "quantity": "0.10000",
                  "price": "57500.00",
                  "clientOrderId": "cb-plus-15"
                }
                """;

        MvcResult result =
                mockMvc.perform(
                                post("/orders")
                                        .header(HeaderConstants.X_USER_ID, testUserId.toString())
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(body))
                        .andExpect(status().isBadRequest())
                        .andExpect(jsonPath("$.code").value("CIRCUIT_BREAKER_TRIGGERED"))
                        .andReturn();

        ApiErrorResponse error =
                objectMapper.readValue(
                        result.getResponse().getContentAsString(), ApiErrorResponse.class);
        assertThat(error.message()).contains("50000");
        assertThat(error.message()).contains("+15.00%");
        assertThat(capturedWalletRequests).isEmpty();
    }

    @Test
    @DisplayName(
            "POST /orders rejects LIMIT order at -15% deviation with 400 CIRCUIT_BREAKER_TRIGGERED")
    void shouldRejectLimitOrderAtMinus15PercentDeviation() throws Exception {
        String body =
                """
                {
                  "symbol": "BTC_USDT",
                  "side": "SELL",
                  "type": "LIMIT",
                  "quantity": "0.10000",
                  "price": "42500.00",
                  "clientOrderId": "cb-minus-15"
                }
                """;

        MvcResult result =
                mockMvc.perform(
                                post("/orders")
                                        .header(HeaderConstants.X_USER_ID, testUserId.toString())
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(body))
                        .andExpect(status().isBadRequest())
                        .andExpect(jsonPath("$.code").value("CIRCUIT_BREAKER_TRIGGERED"))
                        .andReturn();

        ApiErrorResponse error =
                objectMapper.readValue(
                        result.getResponse().getContentAsString(), ApiErrorResponse.class);
        assertThat(error.message()).contains("50000");
        assertThat(error.message()).contains("-15.00%");
        assertThat(capturedWalletRequests).isEmpty();
    }

    @Test
    @DisplayName("POST /orders accepts LIMIT order at exact +10% boundary")
    void shouldAllowLimitOrderAtExact10PercentBoundary() throws Exception {
        String body =
                """
                {
                  "symbol": "BTC_USDT",
                  "side": "BUY",
                  "type": "LIMIT",
                  "quantity": "0.10000",
                  "price": "55000.00",
                  "clientOrderId": "cb-exact-10"
                }
                """;

        mockMvc.perform(
                        post("/orders")
                                .header(HeaderConstants.X_USER_ID, testUserId.toString())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(body))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.status").value("PENDING_NEW"));

        assertThat(capturedWalletRequests).hasSize(1);
    }

    @Test
    @DisplayName(
            "POST /orders accepts STOP_LIMIT with stopPrice outside ±10% when price is within ±10% of stopPrice")
    void shouldAllowStopLimitWithFarStopPriceAndValidLimitSpread() throws Exception {
        String body =
                """
                {
                  "symbol": "BTC_USDT",
                  "side": "SELL",
                  "type": "STOP_LIMIT",
                  "quantity": "0.10000",
                  "stopPrice": "42000.00",
                  "price": "41800.00",
                  "clientOrderId": "cb-stop-limit-ok"
                }
                """;

        mockMvc.perform(
                        post("/orders")
                                .header(HeaderConstants.X_USER_ID, testUserId.toString())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(body))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.status").value("PENDING_NEW"));

        assertThat(capturedWalletRequests).hasSize(1);
    }

    @Test
    @DisplayName(
            "POST /orders fails closed with 503 when Redis reference price is missing or stale")
    void shouldReturn503WhenReferencePriceMissingOrStale() throws Exception {
        String body =
                """
                {
                  "symbol": "BTC_USDT",
                  "side": "BUY",
                  "type": "LIMIT",
                  "quantity": "0.10000",
                  "price": "50000.00",
                  "clientOrderId": "cb-unavailable"
                }
                """;

        // 1. Missing key
        stringRedisTemplate.delete("ticker:BTC_USDT");
        mockMvc.perform(
                        post("/orders")
                                .header(HeaderConstants.X_USER_ID, testUserId.toString())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(body))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("SERVICE_UNAVAILABLE"));

        // 2. Stale timestamp (> 60s old)
        seedTickerReferencePrice(
                "BTC_USDT", "50000.00", Instant.now().minusSeconds(120).toEpochMilli());
        mockMvc.perform(
                        post("/orders")
                                .header(HeaderConstants.X_USER_ID, testUserId.toString())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(body))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("SERVICE_UNAVAILABLE"));

        assertThat(capturedWalletRequests).isEmpty();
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

    private void respondSuccess(HttpExchange exchange, ReserveBalanceRequest req)
            throws IOException {
        ReserveBalanceResponse res =
                new ReserveBalanceResponse(
                        req.userId(),
                        req.orderId(),
                        req.asset(),
                        req.amount(),
                        new BigDecimal("10000.00"));
        writeJson(exchange, 200, ApiResponse.ok(res));
    }

    private void writeJson(HttpExchange exchange, int statusCode, Object payload)
            throws IOException {
        byte[] bytes = objectMapper.writeValueAsString(payload).getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", MediaType.APPLICATION_JSON_VALUE);
        exchange.sendResponseHeaders(statusCode, bytes.length);
        try (OutputStream os = exchange.getResponseBody()) {
            os.write(bytes);
        }
    }
}
