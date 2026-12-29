package com.cryptoexchange.trading;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.cryptoexchange.common.constant.KafkaTopicConstants;
import com.cryptoexchange.common.dto.ReserveBalanceRequest;
import com.cryptoexchange.common.dto.ReserveBalanceResponse;
import com.cryptoexchange.common.enums.OrderStatus;
import com.cryptoexchange.common.model.Symbol;
import com.cryptoexchange.common.response.ApiResponse;
import com.cryptoexchange.common.util.FixedPoint;
import com.cryptoexchange.trading.config.LiquidityBotProperties;
import com.cryptoexchange.trading.domain.OrderEntity;
import com.cryptoexchange.trading.kafka.KafkaListenerTestSupport;
import com.cryptoexchange.trading.kafka.OrderCommandConsumer;
import com.cryptoexchange.trading.orderbook.OrderBookDepth;
import com.cryptoexchange.trading.repository.OrderRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.apache.kafka.clients.admin.AdminClient;
import org.apache.kafka.clients.admin.AdminClientConfig;
import org.apache.kafka.clients.admin.NewTopic;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.config.KafkaListenerEndpointRegistry;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.utility.DockerImageName;

@SpringBootTest
@DirtiesContext
class LiquiditySeederBotIT {

    private static final Symbol BTC_USDT = Symbol.of("BTC_USDT");
    private static final int PARTITION_COUNT = 6;
    private static final DockerImageName KAFKA_IMAGE = DockerImageName.parse("apache/kafka:3.8.0");
    private static final DockerImageName REDIS_IMAGE = DockerImageName.parse("redis:7.2-alpine");
    private static final DockerImageName TIMESCALE_IMAGE =
            DockerImageName.parse("timescale/timescaledb:2.16.1-pg16")
                    .asCompatibleSubstituteFor("postgres");

    @TempDir static Path snapshotTempDir;

    private static PostgreSQLContainer<?> postgresContainer;
    private static GenericContainer<?> redisContainer;
    private static KafkaContainer kafkaContainer;
    private static HttpServer mockWalletServer;

    @Autowired private LiquidityBotProperties botProperties;
    @Autowired private OrderCommandConsumer orderCommandConsumer;
    @Autowired private KafkaListenerEndpointRegistry listenerEndpointRegistry;
    @Autowired private OrderRepository orderRepository;
    @Autowired private StringRedisTemplate stringRedisTemplate;
    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private ObjectMapper objectMapper;

    @DynamicPropertySource
    static void configureInfrastructure(DynamicPropertyRegistry registry) throws IOException {
        synchronized (LiquiditySeederBotIT.class) {
            if (!isLocalTradingDbReachable()
                    && (postgresContainer == null || !postgresContainer.isRunning())) {
                PostgreSQLContainer<?> pg = new PostgreSQLContainer<>(TIMESCALE_IMAGE);
                pg.withDatabaseName("trading_db");
                pg.withUsername("crypto_admin");
                pg.withPassword("crypto_secret");
                pg.start();
                postgresContainer = pg;
            }
            if (!isPortReachable(6379) && (redisContainer == null || !redisContainer.isRunning())) {
                GenericContainer<?> redis = new GenericContainer<>(REDIS_IMAGE);
                redis.withExposedPorts(6379);
                redis.start();
                redisContainer = redis;
            }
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
                        exchange -> respondWalletSuccess(exchange, mapper));
                server.start();
                mockWalletServer = server;
            }
        }

        if (postgresContainer != null) {
            registry.add("spring.datasource.url", postgresContainer::getJdbcUrl);
            registry.add("spring.datasource.username", postgresContainer::getUsername);
            registry.add("spring.datasource.password", postgresContainer::getPassword);
        } else {
            registry.add(
                    "spring.datasource.url", () -> "jdbc:postgresql://localhost:5432/trading_db");
            registry.add("spring.datasource.username", () -> "crypto_admin");
            registry.add("spring.datasource.password", () -> "crypto_secret");
        }
        if (redisContainer != null) {
            registry.add("spring.data.redis.host", redisContainer::getHost);
            registry.add("spring.data.redis.port", redisContainer::getFirstMappedPort);
        } else {
            registry.add("spring.data.redis.host", () -> "localhost");
            registry.add("spring.data.redis.port", () -> 6379);
        }
        registry.add("spring.kafka.bootstrap-servers", kafkaContainer::getBootstrapServers);
        registry.add(
                "trading.wallet-service.base-url",
                () -> "http://127.0.0.1:" + mockWalletServer.getAddress().getPort());
        registry.add("trading.snapshot.directory", () -> snapshotTempDir.toString());
        registry.add("trading.outbox.enabled", () -> "true");
        registry.add("trading.outbox.poll-interval-ms", () -> "100");
        registry.add("trading.kafka.db-sync.auto-startup", () -> "true");
        registry.add("trading.liquidity-bot.enabled", () -> "true");
        registry.add("trading.liquidity-bot.layers", () -> "3");
        registry.add("trading.liquidity-bot.spread-percent", () -> "0.5");
        registry.add("trading.liquidity-bot.order-size", () -> "0.01");
        registry.add("trading.liquidity-bot.symbols", () -> "BTC_USDT");
        registry.add("trading.liquidity-bot.refresh-interval-ms", () -> "2000");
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
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to create test Kafka topics", ex);
        }
    }

    private static void respondWalletSuccess(HttpExchange exchange, ObjectMapper mapper)
            throws IOException {
        byte[] requestBytes = exchange.getRequestBody().readAllBytes();
        ReserveBalanceRequest req = mapper.readValue(requestBytes, ReserveBalanceRequest.class);
        ReserveBalanceResponse res =
                new ReserveBalanceResponse(
                        req.userId(),
                        req.orderId(),
                        req.asset(),
                        req.amount(),
                        new BigDecimal("1000000.00"));
        byte[] responseBytes =
                mapper.writeValueAsString(ApiResponse.ok(res)).getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.sendResponseHeaders(200, responseBytes.length);
        try (OutputStream os = exchange.getResponseBody()) {
            os.write(responseBytes);
        }
    }

    private static boolean isPortReachable(int port) {
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress("localhost", port), 500);
            return true;
        } catch (IOException ex) {
            return false;
        }
    }

    private static boolean isLocalTradingDbReachable() {
        try (Connection ignored =
                DriverManager.getConnection(
                        "jdbc:postgresql://localhost:5432/trading_db",
                        "crypto_admin",
                        "crypto_secret")) {
            return true;
        } catch (SQLException ex) {
            return false;
        }
    }

    @AfterAll
    static synchronized void tearDownInfrastructure() {
        if (mockWalletServer != null) {
            mockWalletServer.stop(0);
            mockWalletServer = null;
        }
        if (kafkaContainer != null && kafkaContainer.isRunning()) {
            kafkaContainer.stop();
        }
        if (redisContainer != null && redisContainer.isRunning()) {
            redisContainer.stop();
        }
        if (postgresContainer != null && postgresContainer.isRunning()) {
            postgresContainer.stop();
        }
    }

    @BeforeEach
    void waitForEngineReady() {
        KafkaListenerTestSupport.awaitMatchingEngineReady(
                listenerEndpointRegistry, orderCommandConsumer, PARTITION_COUNT);
        KafkaListenerTestSupport.awaitDbSyncReady(listenerEndpointRegistry, 2, PARTITION_COUNT);
    }

    @AfterEach
    void cleanUp() {
        stringRedisTemplate.delete("ticker:BTC_USDT");
        UUID botUserId = botProperties.botUserId();
        jdbcTemplate.update(
                "DELETE FROM outbox_events WHERE aggregate_id IN (SELECT id::text FROM orders"
                        + " WHERE user_id = ?)",
                botUserId);
        jdbcTemplate.update("DELETE FROM orders WHERE user_id = ?", botUserId);
    }

    @Test
    @DisplayName(
            "Liquidity bot reads Redis ticker, seeds layered bid/ask depth via matching engine,"
                    + " and refreshes stale orders on price update")
    void seedsOrderBookDepthAndRefreshesStaleOrders() {
        seedTickerReferencePrice("BTC_USDT", "50000.00", Instant.now().toEpochMilli());

        await().atMost(Duration.ofSeconds(15))
                .untilAsserted(
                        () -> {
                            OrderBookDepth depth =
                                    orderCommandConsumer.getOrCreateEngine(BTC_USDT).getDepth(10);
                            assertThat(depth.bids()).hasSize(3);
                            assertThat(depth.asks()).hasSize(3);
                            assertThat(depth.bids().get(0).price())
                                    .isEqualTo(
                                            FixedPoint.fromBigDecimal(new BigDecimal("49750.00")));
                            assertThat(depth.bids().get(1).price())
                                    .isEqualTo(
                                            FixedPoint.fromBigDecimal(new BigDecimal("49500.00")));
                            assertThat(depth.bids().get(2).price())
                                    .isEqualTo(
                                            FixedPoint.fromBigDecimal(new BigDecimal("49250.00")));
                            assertThat(depth.asks().get(0).price())
                                    .isEqualTo(
                                            FixedPoint.fromBigDecimal(new BigDecimal("50250.00")));
                            assertThat(depth.asks().get(1).price())
                                    .isEqualTo(
                                            FixedPoint.fromBigDecimal(new BigDecimal("50500.00")));
                            assertThat(depth.asks().get(2).price())
                                    .isEqualTo(
                                            FixedPoint.fromBigDecimal(new BigDecimal("50750.00")));
                            long expectedVolume = FixedPoint.fromBigDecimal(new BigDecimal("0.01"));
                            assertThat(depth.bids())
                                    .allSatisfy(
                                            level ->
                                                    assertThat(level.totalVolume())
                                                            .isEqualTo(expectedVolume));
                            assertThat(depth.asks())
                                    .allSatisfy(
                                            level ->
                                                    assertThat(level.totalVolume())
                                                            .isEqualTo(expectedVolume));

                            List<OrderEntity> restingOrders =
                                    orderRepository.findByUserIdAndSymbolAndStatusIn(
                                            botProperties.botUserId(),
                                            "BTC_USDT",
                                            Set.of(OrderStatus.NEW));
                            assertThat(restingOrders).hasSize(6);
                        });

        List<UUID> initialOrderIds =
                orderRepository
                        .findByUserIdAndSymbolAndStatusIn(
                                botProperties.botUserId(), "BTC_USDT", Set.of(OrderStatus.NEW))
                        .stream()
                        .map(OrderEntity::getId)
                        .toList();

        // Update reference price and let the @Scheduled bot cancel stale orders and place new
        // layers
        seedTickerReferencePrice("BTC_USDT", "51000.00", Instant.now().toEpochMilli());

        await().atMost(Duration.ofSeconds(15))
                .untilAsserted(
                        () -> {
                            List<OrderEntity> cancelledOrders =
                                    orderRepository.findByUserIdAndSymbolAndStatusIn(
                                            botProperties.botUserId(),
                                            "BTC_USDT",
                                            EnumSet.of(OrderStatus.CANCELLED));
                            assertThat(cancelledOrders)
                                    .extracting(OrderEntity::getId)
                                    .containsAll(initialOrderIds);

                            OrderBookDepth refreshedDepth =
                                    orderCommandConsumer.getOrCreateEngine(BTC_USDT).getDepth(10);
                            assertThat(refreshedDepth.bids()).hasSize(3);
                            assertThat(refreshedDepth.asks()).hasSize(3);
                            assertThat(refreshedDepth.bids().get(0).price())
                                    .isEqualTo(
                                            FixedPoint.fromBigDecimal(new BigDecimal("50745.00")));
                            assertThat(refreshedDepth.asks().get(0).price())
                                    .isEqualTo(
                                            FixedPoint.fromBigDecimal(new BigDecimal("51255.00")));
                        });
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
}
