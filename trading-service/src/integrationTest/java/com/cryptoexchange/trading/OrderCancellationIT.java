package com.cryptoexchange.trading;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.cryptoexchange.common.constant.HeaderConstants;
import com.cryptoexchange.common.constant.KafkaTopicConstants;
import com.cryptoexchange.common.dto.ReserveBalanceRequest;
import com.cryptoexchange.common.dto.ReserveBalanceResponse;
import com.cryptoexchange.common.enums.CancellationReason;
import com.cryptoexchange.common.enums.OrderSide;
import com.cryptoexchange.common.enums.OrderStatus;
import com.cryptoexchange.common.event.DomainEvent;
import com.cryptoexchange.common.event.OrderCancelledEvent;
import com.cryptoexchange.common.model.Symbol;
import com.cryptoexchange.common.response.ApiResponse;
import com.cryptoexchange.trading.kafka.KafkaListenerTestSupport;
import com.cryptoexchange.trading.kafka.OrderCommandConsumer;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.apache.kafka.clients.admin.AdminClient;
import org.apache.kafka.clients.admin.AdminClientConfig;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.ConsumerRecords;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.config.KafkaListenerEndpointRegistry;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.utility.DockerImageName;

@AutoConfigureMockMvc
@DirtiesContext
class OrderCancellationIT extends AbstractTradingIT {

    private static final int PARTITION_COUNT = 6;
    private static final Symbol SYMBOL = Symbol.of("BTC_USDT");
    private static final DockerImageName KAFKA_IMAGE = DockerImageName.parse("apache/kafka:3.8.0");

    @TempDir static Path snapshotTempDir;

    private static KafkaContainer kafkaContainer;
    private static HttpServer mockWalletServer;

    @Autowired private MockMvc mockMvc;
    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private StringRedisTemplate stringRedisTemplate;
    @Autowired private OrderCommandConsumer orderCommandConsumer;
    @Autowired private KafkaListenerEndpointRegistry listenerEndpointRegistry;

    private final List<UUID> createdUsers = new ArrayList<>();

    @DynamicPropertySource
    static void configureEndToEndInfrastructure(DynamicPropertyRegistry registry)
            throws IOException {
        synchronized (OrderCancellationIT.class) {
            if (kafkaContainer == null || !kafkaContainer.isRunning()) {
                kafkaContainer = new KafkaContainer(KAFKA_IMAGE);
                kafkaContainer.start();
                createTopics(kafkaContainer.getBootstrapServers());
            }
            if (mockWalletServer == null) {
                HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
                ObjectMapper mapper = new ObjectMapper().findAndRegisterModules();
                server.createContext(
                        "/internal/v1/wallets/reserve",
                        exchange -> {
                            byte[] requestBytes = exchange.getRequestBody().readAllBytes();
                            ReserveBalanceRequest req =
                                    mapper.readValue(requestBytes, ReserveBalanceRequest.class);
                            ReserveBalanceResponse body =
                                    new ReserveBalanceResponse(
                                            req.userId(),
                                            req.orderId(),
                                            req.asset(),
                                            new BigDecimal("100000.00000000"),
                                            req.amount());
                            byte[] json = mapper.writeValueAsBytes(ApiResponse.ok(body));
                            exchange.getResponseHeaders().set("Content-Type", "application/json");
                            exchange.sendResponseHeaders(200, json.length);
                            try (OutputStream out = exchange.getResponseBody()) {
                                out.write(json);
                            }
                        });
                server.start();
                mockWalletServer = server;
            }
        }
        registry.add("spring.kafka.bootstrap-servers", kafkaContainer::getBootstrapServers);
        registry.add("trading.snapshot.directory", () -> snapshotTempDir.toString());
        registry.add(
                "trading.wallet-service.base-url",
                () -> "http://127.0.0.1:" + mockWalletServer.getAddress().getPort());
        registry.add("trading.outbox.enabled", () -> "true");
        registry.add("trading.outbox.poll-interval-ms", () -> "100");
        registry.add("trading.kafka.db-sync.auto-startup", () -> "true");
    }

    @AfterAll
    static synchronized void tearDownInfrastructure() {
        if (mockWalletServer != null) {
            mockWalletServer.stop(0);
            mockWalletServer = null;
        }
        if (kafkaContainer != null && kafkaContainer.isRunning()) {
            kafkaContainer.stop();
            kafkaContainer = null;
        }
    }

    @BeforeEach
    void setUp() {
        createdUsers.clear();
        seedTickerReferencePrice("BTC_USDT", "50000.00", Instant.now().toEpochMilli());
        KafkaListenerTestSupport.awaitMatchingEngineReady(
                listenerEndpointRegistry, orderCommandConsumer, PARTITION_COUNT);
        KafkaListenerTestSupport.awaitDbSyncReady(listenerEndpointRegistry, 2, PARTITION_COUNT);
    }

    @AfterEach
    void cleanUp() {
        stringRedisTemplate.delete("ticker:BTC_USDT");
        for (UUID userId : createdUsers) {
            jdbcTemplate.update(
                    "DELETE FROM outbox_events WHERE aggregate_id IN (SELECT id::text FROM orders"
                            + " WHERE user_id = ?)",
                    userId);
            jdbcTemplate.update(
                    "DELETE FROM trades WHERE buyer_user_id = ? OR seller_user_id = ?",
                    userId,
                    userId);
            jdbcTemplate.update("DELETE FROM orders WHERE user_id = ?", userId);
        }
    }

    @Test
    @DisplayName(
            "End-to-end: place order -> NEW -> DELETE /api/v1/trading/orders/{id} -> engine unlinks"
                    + " and emits ORDER_CANCELLED -> DB status CANCELLED")
    void placeAndCancelNewOrderEndToEnd() throws Exception {
        UUID buyerId = registerUser();

        UUID orderId = placeLimitOrder(buyerId, "BUY", "49000.00", "0.10000", "cancel-e2e-new");

        awaitOrderStatus(orderId, OrderStatus.NEW);
        assertThat(orderCommandConsumer.getOrCreateEngine(SYMBOL).containsOrder(orderId)).isTrue();

        try (KafkaConsumer<String, String> orderEventsConsumer =
                createOrderEventsConsumer("cancel-it-new-" + UUID.randomUUID())) {
            mockMvc.perform(
                            delete("/api/v1/trading/orders/{orderId}", orderId)
                                    .header(HeaderConstants.X_USER_ID, buyerId.toString())
                                    .header(HeaderConstants.X_TRACE_ID, "trace-cancel-new"))
                    .andExpect(status().isAccepted())
                    .andExpect(jsonPath("$.data.id").value(orderId.toString()))
                    .andExpect(jsonPath("$.data.status").value("NEW"));

            awaitOrderStatus(orderId, OrderStatus.CANCELLED);

            assertThat(orderCommandConsumer.getOrCreateEngine(SYMBOL).containsOrder(orderId))
                    .isFalse();

            mockMvc.perform(
                            get("/orders/{orderId}", orderId)
                                    .header(HeaderConstants.X_USER_ID, buyerId.toString()))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.status").value("CANCELLED"));

            OrderCancelledEvent cancelledEvent =
                    awaitOrderCancelledEvent(orderEventsConsumer, orderId);
            assertThat(cancelledEvent.orderId()).isEqualTo(orderId);
            assertThat(cancelledEvent.userId()).isEqualTo(buyerId);
            assertThat(cancelledEvent.symbol()).isEqualTo(SYMBOL);
            assertThat(cancelledEvent.side()).isEqualTo(OrderSide.BUY);
            assertThat(cancelledEvent.price()).isEqualByComparingTo("49000.00");
            assertThat(cancelledEvent.remainingQuantity()).isEqualByComparingTo("0.10000");
            assertThat(cancelledEvent.quoteAmount()).isEqualByComparingTo("4900.00");
            assertThat(cancelledEvent.filledQuantity()).isEqualByComparingTo("0");
            assertThat(cancelledEvent.reason()).isEqualTo(CancellationReason.USER_REQUESTED);
            assertThat(cancelledEvent.traceId()).isEqualTo("trace-cancel-new");
        }
    }

    @Test
    @DisplayName(
            "End-to-end: partially filled order can be cancelled, emitting exact remaining and"
                    + " filled quantities")
    void cancelPartiallyFilledOrderEndToEnd() throws Exception {
        UUID sellerId = registerUser();
        UUID buyerId = registerUser();

        UUID sellOrderId =
                placeLimitOrder(sellerId, "SELL", "50500.00", "0.20000", "cancel-e2e-partial-sell");
        awaitOrderStatus(sellOrderId, OrderStatus.NEW);

        UUID buyOrderId =
                placeLimitOrder(buyerId, "BUY", "50500.00", "0.05000", "cancel-e2e-partial-buy");
        awaitOrderStatus(buyOrderId, OrderStatus.FILLED);
        awaitOrderStatus(sellOrderId, OrderStatus.PARTIALLY_FILLED);

        try (KafkaConsumer<String, String> orderEventsConsumer =
                createOrderEventsConsumer("cancel-it-partial-" + UUID.randomUUID())) {
            mockMvc.perform(
                            delete("/api/v1/trading/orders/{orderId}", sellOrderId)
                                    .header(HeaderConstants.X_USER_ID, sellerId.toString())
                                    .header(HeaderConstants.X_TRACE_ID, "trace-cancel-partial"))
                    .andExpect(status().isAccepted())
                    .andExpect(jsonPath("$.data.id").value(sellOrderId.toString()))
                    .andExpect(jsonPath("$.data.status").value("PARTIALLY_FILLED"));

            awaitOrderStatus(sellOrderId, OrderStatus.CANCELLED);

            assertThat(orderCommandConsumer.getOrCreateEngine(SYMBOL).containsOrder(sellOrderId))
                    .isFalse();

            OrderCancelledEvent cancelledEvent =
                    awaitOrderCancelledEvent(orderEventsConsumer, sellOrderId);
            assertThat(cancelledEvent.side()).isEqualTo(OrderSide.SELL);
            assertThat(cancelledEvent.remainingQuantity()).isEqualByComparingTo("0.15000");
            assertThat(cancelledEvent.filledQuantity()).isEqualByComparingTo("0.05000");
            assertThat(cancelledEvent.quoteAmount()).isNull();
            assertThat(cancelledEvent.reason()).isEqualTo(CancellationReason.USER_REQUESTED);

            mockMvc.perform(
                            get("/orders/{orderId}", sellOrderId)
                                    .header(HeaderConstants.X_USER_ID, sellerId.toString()))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.status").value("CANCELLED"))
                    .andExpect(jsonPath("$.data.filledQuantity").value("0.05000000"));
        }
    }

    @Test
    @DisplayName(
            "DELETE /api/v1/trading/orders/{id} enforces authentication, ownership, existence, and"
                    + " cancellable status")
    void enforcesAuthOwnershipAndCancellableStatus() throws Exception {
        UUID ownerId = registerUser();
        UUID otherUserId = registerUser();

        UUID orderId = placeLimitOrder(ownerId, "BUY", "48000.00", "0.10000", "cancel-e2e-guards");
        awaitOrderStatus(orderId, OrderStatus.NEW);

        // 1. Unauthenticated -> 401
        mockMvc.perform(delete("/api/v1/trading/orders/{orderId}", orderId))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHORIZED"));

        // 2. Unknown order -> 404
        mockMvc.perform(
                        delete("/api/v1/trading/orders/{orderId}", UUID.randomUUID())
                                .header(HeaderConstants.X_USER_ID, ownerId.toString()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("ORDER_NOT_FOUND"));

        // 3. Different user -> 403 and no CANCEL_ORDER outbox row written
        mockMvc.perform(
                        delete("/api/v1/trading/orders/{orderId}", orderId)
                                .header(HeaderConstants.X_USER_ID, otherUserId.toString()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
        assertThat(countCancelOutboxEvents(orderId)).isZero();

        // 4. Cancel as owner -> succeeds and transitions to CANCELLED
        mockMvc.perform(
                        delete("/api/v1/trading/orders/{orderId}", orderId)
                                .header(HeaderConstants.X_USER_ID, ownerId.toString()))
                .andExpect(status().isAccepted());
        awaitOrderStatus(orderId, OrderStatus.CANCELLED);
        assertThat(countCancelOutboxEvents(orderId)).isEqualTo(1);

        // 5. Re-cancelling an already CANCELLED order -> 400 ORDER_ALREADY_TERMINATED, no new row
        mockMvc.perform(
                        delete("/api/v1/trading/orders/{orderId}", orderId)
                                .header(HeaderConstants.X_USER_ID, ownerId.toString()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("ORDER_ALREADY_TERMINATED"));
        assertThat(countCancelOutboxEvents(orderId)).isEqualTo(1);
    }

    private UUID registerUser() {
        UUID userId = UUID.randomUUID();
        createdUsers.add(userId);
        return userId;
    }

    private UUID placeLimitOrder(
            UUID userId, String side, String price, String quantity, String clientOrderId)
            throws Exception {
        String body =
                objectMapper.writeValueAsString(
                        Map.of(
                                "symbol", "BTC_USDT",
                                "side", side,
                                "type", "LIMIT",
                                "quantity", quantity,
                                "price", price,
                                "clientOrderId", clientOrderId));

        MvcResult result =
                mockMvc.perform(
                                post("/api/v1/trading/orders")
                                        .header(HeaderConstants.X_USER_ID, userId.toString())
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(body))
                        .andExpect(status().isCreated())
                        .andReturn();

        return UUID.fromString(
                objectMapper
                        .readTree(result.getResponse().getContentAsString())
                        .path("data")
                        .path("id")
                        .asText());
    }

    private void awaitOrderStatus(UUID orderId, OrderStatus expected) {
        await().atMost(Duration.ofSeconds(15))
                .pollInterval(Duration.ofMillis(100))
                .untilAsserted(
                        () -> {
                            String status =
                                    jdbcTemplate.queryForObject(
                                            "SELECT status FROM orders WHERE id = ?",
                                            String.class,
                                            orderId);
                            assertThat(status).isEqualTo(expected.name());
                        });
    }

    private int countCancelOutboxEvents(UUID orderId) {
        Integer count =
                jdbcTemplate.queryForObject(
                        "SELECT COUNT(*) FROM outbox_events WHERE aggregate_id = ? AND event_type"
                                + " = 'CANCEL_ORDER'",
                        Integer.class,
                        orderId.toString());
        return count != null ? count : 0;
    }

    private KafkaConsumer<String, String> createOrderEventsConsumer(String groupId) {
        Map<String, Object> props =
                Map.of(
                        ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG,
                        kafkaContainer.getBootstrapServers(),
                        ConsumerConfig.GROUP_ID_CONFIG,
                        groupId,
                        ConsumerConfig.AUTO_OFFSET_RESET_CONFIG,
                        "earliest",
                        ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG,
                        StringDeserializer.class,
                        ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG,
                        StringDeserializer.class);
        KafkaConsumer<String, String> consumer = new KafkaConsumer<>(props);
        consumer.subscribe(Collections.singletonList(KafkaTopicConstants.ORDER_EVENTS));
        return consumer;
    }

    private OrderCancelledEvent awaitOrderCancelledEvent(
            KafkaConsumer<String, String> consumer, UUID orderId) throws Exception {
        long deadline = System.currentTimeMillis() + 15_000L;
        while (System.currentTimeMillis() < deadline) {
            ConsumerRecords<String, String> records = consumer.poll(Duration.ofMillis(200));
            for (ConsumerRecord<String, String> record : records) {
                DomainEvent event = objectMapper.readValue(record.value(), DomainEvent.class);
                if (event instanceof OrderCancelledEvent cancelled
                        && cancelled.orderId().equals(orderId)) {
                    return cancelled;
                }
            }
        }
        throw new AssertionError("Timed out waiting for OrderCancelledEvent for order " + orderId);
    }

    private void seedTickerReferencePrice(String symbol, String lastPrice, long timestampMillis) {
        String payload =
                "{\"symbol\":\""
                        + symbol
                        + "\",\"lastPrice\":\""
                        + lastPrice
                        + "\",\"timestamp\":"
                        + timestampMillis
                        + "}";
        stringRedisTemplate.opsForValue().set("ticker:" + symbol, payload);
    }

    private static void createTopics(String bootstrapServers) {
        try (AdminClient admin =
                AdminClient.create(
                        Map.of(AdminClientConfig.BOOTSTRAP_SERVERS_CONFIG, bootstrapServers))) {
            admin.createTopics(
                            List.of(
                                    new NewTopic(
                                            KafkaTopicConstants.ORDER_COMMANDS,
                                            PARTITION_COUNT,
                                            (short) 1),
                                    new NewTopic(
                                            KafkaTopicConstants.ORDER_EVENTS,
                                            PARTITION_COUNT,
                                            (short) 1),
                                    new NewTopic(
                                            KafkaTopicConstants.TRADES,
                                            PARTITION_COUNT,
                                            (short) 1)))
                    .all()
                    .get(15, TimeUnit.SECONDS);
        } catch (Exception e) {
            throw new IllegalStateException("Failed to create test Kafka topics", e);
        }
    }
}
