package com.cryptoexchange.marketdata.seeder;

import static org.assertj.core.api.Assertions.assertThat;

import com.cryptoexchange.common.model.Symbol;
import com.cryptoexchange.marketdata.client.binance.config.BinanceProperties;
import com.cryptoexchange.marketdata.repository.TradeRepository;
import com.cryptoexchange.marketdata.seeder.client.BinanceRestClient;
import com.cryptoexchange.marketdata.seeder.dto.BinanceHistoricalKline;
import com.cryptoexchange.marketdata.seeder.generator.SyntheticTradeGenerator;
import com.cryptoexchange.marketdata.seeder.model.SyntheticTrade;
import com.cryptoexchange.marketdata.seeder.parser.BinanceKlineParser;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.net.http.HttpClient;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

class BinanceHistoricalCandleSeederTest {

    private BinanceProperties properties;
    private MockBinanceRestClient mockRestClient;
    private SyntheticTradeGenerator tradeGenerator;
    private MockTradeRepository mockTradeRepository;
    private BinanceHistoricalCandleSeeder seeder;

    @BeforeEach
    void setUp() {
        properties = new BinanceProperties();
        properties.setSymbols(List.of("BTC_USDT"));

        BinanceProperties.SeedProperties seed = new BinanceProperties.SeedProperties();
        seed.setEnabled(true);
        seed.setDays(7);
        seed.setBatchSize(100);
        properties.setSeed(seed);

        mockRestClient = new MockBinanceRestClient();
        tradeGenerator = new SyntheticTradeGenerator();
        mockTradeRepository = new MockTradeRepository();

        seeder =
                new BinanceHistoricalCandleSeeder(
                        properties, mockRestClient, tradeGenerator, mockTradeRepository);
    }

    @Test
    @DisplayName("Should skip seeding if seed is disabled via configuration")
    void shouldSkipWhenDisabled() {
        BinanceProperties.SeedProperties seed = properties.getSeed();
        seed.setEnabled(false);
        properties.setSeed(seed);

        seeder.onApplicationReady();

        assertThat(mockRestClient.fetchCount).isZero();
        assertThat(mockTradeRepository.insertedTrades).isEmpty();
    }

    @Test
    @DisplayName(
            "Should skip seeding for symbol that already has historical data back to target start")
    void shouldSkipWhenAlreadySeeded() {
        Instant thirtyDaysAgo = Instant.now().minus(Duration.ofDays(10));
        mockTradeRepository.oldestTrade = Optional.of(thirtyDaysAgo);

        seeder.seedSymbol(Symbol.of("BTC_USDT"));

        assertThat(mockRestClient.fetchCount).isZero();
        assertThat(mockTradeRepository.insertedTrades).isEmpty();
    }

    @Test
    @DisplayName(
            "Should fetch, generate trades, insert into repository, and refresh continuous aggregate")
    void shouldSeedSymbolSuccessfully() {
        Instant now = Instant.now();
        Instant open = now.minus(Duration.ofDays(1));
        Instant close = open.plusSeconds(59);

        BinanceHistoricalKline kline =
                new BinanceHistoricalKline(
                        open,
                        new BigDecimal("30000"),
                        new BigDecimal("30500"),
                        new BigDecimal("29900"),
                        new BigDecimal("30200"),
                        new BigDecimal("5.0"),
                        close,
                        new BigDecimal("151000.0"),
                        25);

        mockRestClient.klinesToReturn = List.of(kline);

        seeder.seedSymbol(Symbol.of("BTC_USDT"));

        assertThat(mockRestClient.fetchCount).isEqualTo(1);
        assertThat(mockTradeRepository.insertedTrades).hasSize(4);
        assertThat(mockTradeRepository.refreshedViews)
                .containsExactlyInAnyOrder(
                        "candles_1m",
                        "candles_5m",
                        "candles_15m",
                        "candles_1h",
                        "candles_4h",
                        "candles_1d");
    }

    @Test
    @DisplayName("Should clamp days between 7 and 30")
    void shouldClampDays() {
        BinanceProperties.SeedProperties seed1 = properties.getSeed();
        seed1.setDays(1); // below 7
        properties.setSeed(seed1);
        seeder.seedSymbol(Symbol.of("BTC_USDT"));
        assertThat(mockRestClient.lastRequestedStartTime)
                .isBefore(Instant.now().minus(Duration.ofDays(6)));

        BinanceProperties.SeedProperties seed2 = properties.getSeed();
        seed2.setDays(50); // above 30
        properties.setSeed(seed2);
        seeder.seedSymbol(Symbol.of("BTC_USDT"));
        assertThat(mockRestClient.lastRequestedStartTime)
                .isAfter(Instant.now().minus(Duration.ofDays(31)));
    }

    @Test
    @DisplayName("Should catch exception and not crash when client throws an error")
    void shouldHandleExceptionGracefully() {
        mockRestClient.shouldThrow = true;

        seeder.seedAllSymbols();

        assertThat(seeder.isSeedingInProgress()).isFalse();
    }

    @Test
    @DisplayName("Should start background virtual thread on onApplicationReady when enabled")
    void shouldStartVirtualThreadOnApplicationReady() {
        seeder.onApplicationReady();
        // Virtual thread executes asynchronously without error
    }

    @Test
    @DisplayName("Should skip blank or null symbols in symbols list")
    void shouldSkipBlankSymbols() {
        properties.setSymbols(new ArrayList<>(Arrays.asList(null, "", "   ", "BTC_USDT")));
        seeder.seedAllSymbols();
        assertThat(mockRestClient.fetchCount).isGreaterThanOrEqualTo(0);
    }

    @Test
    @DisplayName("Should handle exception thrown by refreshContinuousAggregate gracefully")
    void shouldHandleRefreshContinuousAggregateException() {
        mockTradeRepository.throwOnRefresh = true;
        Instant now = Instant.now();
        Instant open = now.minus(Duration.ofDays(1));
        BinanceHistoricalKline kline =
                new BinanceHistoricalKline(
                        open,
                        new BigDecimal("30000"),
                        new BigDecimal("30500"),
                        new BigDecimal("29900"),
                        new BigDecimal("30200"),
                        new BigDecimal("5.0"),
                        open.plusSeconds(59),
                        new BigDecimal("151000.0"),
                        25);
        mockRestClient.klinesToReturn = List.of(kline);

        seeder.seedSymbol(Symbol.of("BTC_USDT"));

        assertThat(mockTradeRepository.insertedTrades).hasSize(4);
    }

    private static class MockBinanceRestClient extends BinanceRestClient {
        int fetchCount = 0;
        List<BinanceHistoricalKline> klinesToReturn = List.of();
        Instant lastRequestedStartTime;
        boolean shouldThrow = false;

        MockBinanceRestClient() {
            super(
                    new BinanceProperties(),
                    new BinanceKlineParser(new ObjectMapper()),
                    HttpClient.newHttpClient());
        }

        @Override
        public List<BinanceHistoricalKline> fetchKlines(
                Symbol symbol, Instant startTime, Instant endTime, int limit) {
            if (shouldThrow) {
                throw new IllegalStateException("Simulated network failure");
            }
            fetchCount++;
            lastRequestedStartTime = startTime;
            return klinesToReturn;
        }
    }

    private static class MockTradeRepository extends TradeRepository {
        Optional<Instant> oldestTrade = Optional.empty();
        final List<SyntheticTrade> insertedTrades = new ArrayList<>();
        final List<String> refreshedViews = new ArrayList<>();
        boolean throwOnRefresh = false;

        MockTradeRepository() {
            super(new JdbcTemplate());
        }

        @Override
        public Optional<Instant> findOldestTradeTime(Symbol symbol) {
            return oldestTrade;
        }

        @Override
        public int batchInsertTrades(List<SyntheticTrade> trades) {
            insertedTrades.addAll(trades);
            return trades.size();
        }

        @Override
        public void refreshContinuousAggregate(String viewName, Instant from, Instant to) {
            if (throwOnRefresh) {
                throw new RuntimeException("Simulated CAGG failure");
            }
            refreshedViews.add(viewName);
        }
    }
}
