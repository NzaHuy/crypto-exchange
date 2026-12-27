package com.cryptoexchange.trading;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.cryptoexchange.common.constant.HeaderConstants;
import com.cryptoexchange.common.constant.KafkaTopicConstants;
import com.cryptoexchange.common.dto.ReserveBalanceRequest;
import com.cryptoexchange.common.dto.ReserveBalanceResponse;
import com.cryptoexchange.common.enums.OrderStatus;
import com.cryptoexchange.common.event.DomainEvent;
import com.cryptoexchange.common.event.OrderTriggeredEvent;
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
import java.util.concurrent.CopyOnWriteArrayList;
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
class MarketAndStopLimitOrderIT extends AbstractTradingIT {

    private static final int PARTITION_COUNT = 6;
    private static final Symbol SYMBOL = Symbol.of("BTC_USDT");
    private static final DockerImageName KAFKA_IMAGE = DockerImageName.parse("apache/kafka:3.8.0");

    @TempDir static Path snapshotTempDir;

    private static KafkaContainer kafkaContainer;
    private static HttpServer mockWalletServer;
    private static final List<ReserveBalanceRequest> reserveRequests = new CopyOnWriteArrayList<>();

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
        synchronized (MarketAndStopLimitOrderIT.class) {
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
                            reserveRequests.add(req);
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
        reserveRequests.clear();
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
            "End-to-end MARKET BUY reserves max reference collar (+10%) and fills across resting"
                    + " asks via Kafka")
    void marketBuyReservesMaxCollarAndMatchesEndToEnd() throws Exception {
        UUID sellerId = registerUser();
        UUID buyerId = registerUser();

        UUID ask1 = placeLimitOrder(sellerId, "SELL", "50000.00", "0.05000", "mkt-ask-1");
        UUID ask2 = placeLimitOrder(sellerId, "SELL", "50500.00", "0.05000", "mkt-ask-2");
        awaitOrderStatus(ask1, OrderStatus.NEW);
        awaitOrderStatus(ask2, OrderStatus.NEW);

        UUID marketBuyId = placeMarketOrder(buyerId, "BUY", "0.10000", "mkt-buy-e2e");

        ReserveBalanceRequest buyReserve =
                reserveRequests.stream()
                        .filter(req -> req.orderId().equals(marketBuyId))
                        .findFirst()
                        .orElseThrow();
        assertThat(buyReserve.asset().code()).isEqualTo("USDT");
        // 0.10 * (50000 * 1.10) = 5500.00
        assertThat(buyReserve.amount()).isEqualByComparingTo("5500.00");

        awaitOrderStatus(marketBuyId, OrderStatus.FILLED);
        awaitOrderStatus(ask1, OrderStatus.FILLED);
        awaitOrderStatus(ask2, OrderStatus.FILLED);

        Integer tradeCount =
                jdbcTemplate.queryForObject(
                        "SELECT COUNT(*) FROM trades WHERE buyer_order_id = ?",
                        Integer.class,
                        marketBuyId);
        assertThat(tradeCount).isEqualTo(2);
    }

    @Test
    @DisplayName(
            "End-to-end STOP_LIMIT rests as UNTRIGGERED, triggers on trade LTP, emits"
                    + " ORDER_TRIGGERED, and matches resting liquidity")
    void stopLimitTriggersAndMatchesEndToEnd() throws Exception {
        UUID makerId = registerUser();
        UUID stopUserId = registerUser();
        UUID triggerBuyerId = registerUser();

        UUID stopOrderId =
                placeStopLimitOrder(
                        stopUserId, "BUY", "51000.00", "50000.00", "0.05000", "GTC", "sl-e2e-1");
        awaitOrderStatus(stopOrderId, OrderStatus.UNTRIGGERED);

        UUID askForTrigger =
                placeLimitOrder(makerId, "SELL", "50000.00", "0.10000", "sl-ask-trigger");
        awaitOrderStatus(askForTrigger, OrderStatus.NEW);

        try (KafkaConsumer<String, String> eventsConsumer =
                createOrderEventsConsumer("sl-it-" + UUID.randomUUID())) {
            KafkaListenerTestSupport.awaitConsumerAssignment(eventsConsumer, PARTITION_COUNT);
            UUID triggerBuy =
                    placeLimitOrder(triggerBuyerId, "BUY", "50000.00", "0.05000", "sl-trigger-buy");
            awaitOrderStatus(triggerBuy, OrderStatus.FILLED);
            awaitOrderStatus(stopOrderId, OrderStatus.FILLED);

            OrderTriggeredEvent triggeredEvent =
                    awaitOrderTriggeredEvent(eventsConsumer, stopOrderId);
            assertThat(triggeredEvent.status()).isEqualTo(OrderStatus.TRIGGERED);
            assertThat(triggeredEvent.stopPrice()).isEqualByComparingTo("50000.00");
        }
    }

    @Test
    @DisplayName("End-to-end: UNTRIGGERED STOP_LIMIT order can be cancelled via DELETE /orders")
    void cancelUntriggeredStopLimitOrderEndToEnd() throws Exception {
        UUID userId = registerUser();
        UUID stopOrderId =
                placeStopLimitOrder(
                        userId, "BUY", "52500.00", "52000.00", "0.05000", "GTC", "sl-cancel-1");
        awaitOrderStatus(stopOrderId, OrderStatus.UNTRIGGERED);

        mockMvc.perform(
                        delete("/api/v1/trading/orders/{orderId}", stopOrderId)
                                .header(HeaderConstants.X_USER_ID, userId.toString()))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.data.status").value("UNTRIGGERED"));

        awaitOrderStatus(stopOrderId, OrderStatus.CANCELLED);
        assertThat(orderCommandConsumer.getOrCreateEngine(SYMBOL).containsOrder(stopOrderId))
                .isFalse();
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
                                "price", price,
                                "quantity", quantity,
                                "timeInForce", "GTC",
                                "clientOrderId", clientOrderId));
        return submitOrder(userId, body);
    }

    private UUID placeMarketOrder(UUID userId, String side, String quantity, String clientOrderId)
            throws Exception {
        String body =
                objectMapper.writeValueAsString(
                        Map.of(
                                "symbol", "BTC_USDT",
                                "side", side,
                                "type", "MARKET",
                                "quantity", quantity,
                                "clientOrderId", clientOrderId));
        return submitOrder(userId, body);
    }

    private UUID placeStopLimitOrder(
            UUID userId,
            String side,
            String price,
            String stopPrice,
            String quantity,
            String timeInForce,
            String clientOrderId)
            throws Exception {
        String body =
                objectMapper.writeValueAsString(
                        Map.of(
                                "symbol", "BTC_USDT",
                                "side", side,
                                "type", "STOP_LIMIT",
                                "price", price,
                                "stopPrice", stopPrice,
                                "quantity", quantity,
                                "timeInForce", timeInForce,
                                "clientOrderId", clientOrderId));
        return submitOrder(userId, body);
    }

    private UUID submitOrder(UUID userId, String body) throws Exception {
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

    private void seedTickerReferencePrice(String symbol, String lastPrice, long timestampMs) {
        try {
            String json =
                    objectMapper.writeValueAsString(
                            Map.of(
                                    "symbol", symbol,
                                    "lastPrice", lastPrice,
                                    "timestamp", timestampMs));
            stringRedisTemplate.opsForValue().set("ticker:" + symbol, json);
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to serialize ticker reference price", ex);
        }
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

    private OrderTriggeredEvent awaitOrderTriggeredEvent(
            KafkaConsumer<String, String> consumer, UUID orderId) throws Exception {
        long deadline = System.currentTimeMillis() + 15_000L;
        while (System.currentTimeMillis() < deadline) {
            ConsumerRecords<String, String> records = consumer.poll(Duration.ofMillis(200));
            for (ConsumerRecord<String, String> record : records) {
                DomainEvent event = objectMapper.readValue(record.value(), DomainEvent.class);
                if (event instanceof OrderTriggeredEvent triggered
                        && triggered.orderId().equals(orderId)) {
                    return triggered;
                }
            }
        }
        throw new AssertionError("Timed out waiting for OrderTriggeredEvent for " + orderId);
    }

    private static void createTopics(String bootstrapServers) {
        try (AdminClient admin =
                AdminClient.create(
                        Map.of(AdminClientConfig.BOOTSTRAP_SERVERS_CONFIG, bootstrapServers))) {
            List<NewTopic> topics =
                    List.of(
                            new NewTopic(
                                    KafkaTopicConstants.ORDER_COMMANDS, PARTITION_COUNT, (short) 1),
                            new NewTopic(
                                    KafkaTopicConstants.ORDER_EVENTS, PARTITION_COUNT, (short) 1),
                            new NewTopic(KafkaTopicConstants.TRADES, PARTITION_COUNT, (short) 1));
            admin.createTopics(topics).all().get(15, TimeUnit.SECONDS);
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to create Kafka topics for IT", ex);
        }
    }
}
