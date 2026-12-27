package com.cryptoexchange.trading;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import org.junit.jupiter.api.AfterAll;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * Reusable abstract base class for trading-service integration tests.
 *
 * <p>Manages database connectivity for integration testing, prioritizing local development
 * PostgreSQL on port 5432 and falling back to an on-demand PostgreSQL Testcontainer.
 */
@SpringBootTest
@TestPropertySource(
        properties = {"trading.outbox.enabled=false", "trading.kafka.db-sync.auto-startup=false"})
public abstract class AbstractTradingIT {

    private static final Logger log = LoggerFactory.getLogger(AbstractTradingIT.class);

    private static final DockerImageName TIMESCALE_IMAGE =
            DockerImageName.parse("timescale/timescaledb:2.16.1-pg16")
                    .asCompatibleSubstituteFor("postgres");
    private static final DockerImageName REDIS_IMAGE = DockerImageName.parse("redis:7.2-alpine");

    private static PostgreSQLContainer<?> container;
    private static GenericContainer<?> redisContainer;

    @DynamicPropertySource
    static void configureProperties(DynamicPropertyRegistry registry) {
        if (isLocalTradingDbReachable()) {
            log.info("Local PostgreSQL reachable on port 5432. Reusing local trading_db instance.");
            registry.add(
                    "spring.datasource.url", () -> "jdbc:postgresql://localhost:5432/trading_db");
            registry.add("spring.datasource.username", () -> "crypto_admin");
            registry.add("spring.datasource.password", () -> "crypto_secret");
        } else {
            log.info("Local PostgreSQL not reachable on port 5432. Starting Testcontainer...");
            synchronized (AbstractTradingIT.class) {
                if (container == null || !container.isRunning()) {
                    PostgreSQLContainer<?> pg = new PostgreSQLContainer<>(TIMESCALE_IMAGE);
                    pg.withDatabaseName("trading_db");
                    pg.withUsername("crypto_admin");
                    pg.withPassword("crypto_secret");
                    pg.start();
                    container = pg;
                }
            }
            registry.add("spring.datasource.url", container::getJdbcUrl);
            registry.add("spring.datasource.username", container::getUsername);
            registry.add("spring.datasource.password", container::getPassword);
        }

        if (isPortReachable(6379)) {
            log.info("Local Redis reachable on port 6379. Reusing local Redis instance.");
            registry.add("spring.data.redis.host", () -> "localhost");
            registry.add("spring.data.redis.port", () -> 6379);
        } else {
            log.info("Local Redis not reachable on port 6379. Starting Redis Testcontainer...");
            synchronized (AbstractTradingIT.class) {
                if (redisContainer == null || !redisContainer.isRunning()) {
                    GenericContainer<?> redis = new GenericContainer<>(REDIS_IMAGE);
                    redis.withExposedPorts(6379);
                    redis.start();
                    redisContainer = redis;
                }
            }
            registry.add("spring.data.redis.host", redisContainer::getHost);
            registry.add("spring.data.redis.port", redisContainer::getFirstMappedPort);
        }
    }

    @AfterAll
    static void tearDown() {
        if (container != null) {
            container.stop();
        }
        if (redisContainer != null) {
            redisContainer.stop();
        }
    }

    private static boolean isLocalTradingDbReachable() {
        if (!isPortReachable(5432)) {
            return false;
        }
        String user = System.getenv().getOrDefault("POSTGRES_USER", "crypto_admin");
        String password = System.getenv().getOrDefault("POSTGRES_PASSWORD", "crypto_secret");
        try (Connection ignored =
                DriverManager.getConnection(
                        "jdbc:postgresql://localhost:5432/trading_db", user, password)) {
            return true;
        } catch (SQLException ex) {
            return false;
        }
    }

    private static boolean isPortReachable(int port) {
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress("localhost", port), 500);
            return true;
        } catch (IOException e) {
            return false;
        }
    }
}
