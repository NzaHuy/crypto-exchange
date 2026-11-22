package com.cryptoexchange.marketdata.seeder;

import com.cryptoexchange.common.model.Symbol;
import com.cryptoexchange.marketdata.client.binance.config.BinanceProperties;
import com.cryptoexchange.marketdata.repository.TradeRepository;
import com.cryptoexchange.marketdata.seeder.client.BinanceRestClient;
import com.cryptoexchange.marketdata.seeder.dto.BinanceHistoricalKline;
import com.cryptoexchange.marketdata.seeder.generator.SyntheticTradeGenerator;
import com.cryptoexchange.marketdata.seeder.model.SyntheticTrade;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * Orchestrates background seeding of historical candlestick data from Binance REST API into
 * TimescaleDB.
 *
 * <p>Executes asynchronously on a dedicated Virtual Thread upon {@link ApplicationReadyEvent} to
 * prevent blocking application startup and health check probes. Idempotent: skips symbols that
 * already have data spanning the requested historical window.
 */
@Component
public class BinanceHistoricalCandleSeeder {

    private static final Logger log = LoggerFactory.getLogger(BinanceHistoricalCandleSeeder.class);
    private static final String CAGG_VIEW_1M = "candles_1m";

    private final BinanceProperties properties;
    private final BinanceRestClient restClient;
    private final SyntheticTradeGenerator tradeGenerator;
    private final TradeRepository tradeRepository;

    private final AtomicBoolean seedingInProgress = new AtomicBoolean(false);

    public BinanceHistoricalCandleSeeder(
            BinanceProperties properties,
            BinanceRestClient restClient,
            SyntheticTradeGenerator tradeGenerator,
            TradeRepository tradeRepository) {
        this.properties = Objects.requireNonNull(properties, "properties must not be null");
        this.restClient = Objects.requireNonNull(restClient, "restClient must not be null");
        this.tradeGenerator =
                Objects.requireNonNull(tradeGenerator, "tradeGenerator must not be null");
        this.tradeRepository =
                Objects.requireNonNull(tradeRepository, "tradeRepository must not be null");
    }

    @EventListener(ApplicationReadyEvent.class)
    public void onApplicationReady() {
        if (!properties.getSeed().isEnabled()) {
            log.info(
                    "Historical candle seeding is disabled via configuration (marketdata.binance.seed.enabled=false).");
            return;
        }

        Thread.ofVirtual().name("binance-candle-seeder").start(this::seedAllSymbols);
    }

    /**
     * Seeds historical candle data for all configured symbols. Can be invoked directly in
     * integration tests.
     */
    public void seedAllSymbols() {
        if (!seedingInProgress.compareAndSet(false, true)) {
            log.warn(
                    "Historical candle seeding is already in progress, skipping concurrent trigger.");
            return;
        }

        try {
            log.info("Starting historical candle seeding process on background Virtual Thread...");
            for (String rawSymbol : properties.getSymbols()) {
                if (rawSymbol == null || rawSymbol.isBlank()) {
                    continue;
                }
                try {
                    Symbol symbol = Symbol.parse(rawSymbol);
                    seedSymbol(symbol);
                } catch (Exception ex) {
                    log.error(
                            "Failed to seed historical candles for symbol {}: {}",
                            rawSymbol,
                            ex.getMessage(),
                            ex);
                }
            }
            log.info("Historical candle seeding completed successfully for configured symbols.");
        } catch (Exception e) {
            log.error(
                    "Historical candle seeding encountered an unexpected error: {}",
                    e.getMessage(),
                    e);
        } finally {
            seedingInProgress.set(false);
        }
    }

    /**
     * Seeds historical data for a specific trading pair.
     *
     * @param symbol trading pair
     */
    public void seedSymbol(Symbol symbol) {
        Objects.requireNonNull(symbol, "symbol must not be null");

        BinanceProperties.SeedProperties seed = properties.getSeed();
        int configuredDays = seed.getDays();
        int days = configuredDays;
        if (days < 7) {
            log.warn(
                    "Configured seed days ({}) is below minimum allowed (7); clamping to 7 days.",
                    configuredDays);
            days = 7;
        } else if (days > 30) {
            log.warn(
                    "Configured seed days ({}) exceeds maximum allowed (30); clamping to 30 days.",
                    configuredDays);
            days = 30;
        }

        Instant now = Instant.now();
        Instant targetStartTime = now.minus(Duration.ofDays(days)).truncatedTo(ChronoUnit.MINUTES);
        Instant targetEndTime = now.truncatedTo(ChronoUnit.MINUTES).minus(Duration.ofMinutes(1));

        if (targetEndTime.isBefore(targetStartTime)) {
            log.warn(
                    "Target end time {} is before start time {}, skipping symbol {}",
                    targetEndTime,
                    targetStartTime,
                    symbol);
            return;
        }

        Optional<Instant> oldestTrade = tradeRepository.findOldestTradeTime(symbol);
        if (oldestTrade.isPresent()) {
            Instant oldest = oldestTrade.get();
            // If data already covers within 5 minutes of target start time, consider it already
            // seeded
            if (!oldest.isAfter(targetStartTime.plus(Duration.ofMinutes(5)))) {
                log.info(
                        "Symbol {} already has historical data back to {} (target start: {}). Skipping seeding.",
                        symbol.value(),
                        oldest,
                        targetStartTime);
                return;
            }
        }

        log.info(
                "Seeding {} days of historical candles for symbol {} (from {} to {})...",
                days,
                symbol.value(),
                targetStartTime,
                targetEndTime);

        int batchSize = seed.getBatchSize();
        Instant currentStart = targetStartTime;
        long totalKlines = 0;
        long totalTrades = 0;

        while (!currentStart.isAfter(targetEndTime)) {
            List<BinanceHistoricalKline> klines =
                    restClient.fetchKlines(symbol, currentStart, targetEndTime, batchSize);

            if (klines.isEmpty()) {
                log.debug(
                        "No further klines returned for symbol {} starting at {}",
                        symbol.value(),
                        currentStart);
                break;
            }

            List<SyntheticTrade> trades = tradeGenerator.generateAll(symbol, klines);
            int inserted = tradeRepository.batchInsertTrades(trades);
            totalKlines += klines.size();
            totalTrades += inserted;

            BinanceHistoricalKline lastKline = klines.get(klines.size() - 1);
            Instant nextStart = lastKline.openTime().plus(Duration.ofMinutes(1));

            if (!nextStart.isAfter(currentStart)) {
                // Defensive guard against infinite loop if Binance returns same open time
                currentStart = currentStart.plus(Duration.ofMinutes(klines.size()));
            } else {
                currentStart = nextStart;
            }

            if (klines.size() < batchSize) {
                // Reached the end of available historical data up to targetEndTime
                break;
            }
        }

        log.info(
                "Seeded {} klines ({} synthetic trades inserted) for symbol {}. Refreshing continuous aggregate {}...",
                totalKlines,
                totalTrades,
                symbol.value(),
                CAGG_VIEW_1M);

        try {
            tradeRepository.refreshContinuousAggregate(
                    CAGG_VIEW_1M, targetStartTime, targetEndTime.plus(Duration.ofMinutes(1)));
            log.info(
                    "Continuous aggregate {} refreshed successfully for symbol {}.",
                    CAGG_VIEW_1M,
                    symbol.value());
        } catch (Exception e) {
            log.warn(
                    "Failed to refresh continuous aggregate {} for symbol {}: {}. Will rely on scheduled policy.",
                    CAGG_VIEW_1M,
                    symbol.value(),
                    e.getMessage());
        }
    }

    public boolean isSeedingInProgress() {
        return seedingInProgress.get();
    }
}
