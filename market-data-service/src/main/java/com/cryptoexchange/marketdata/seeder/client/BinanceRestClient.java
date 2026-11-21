package com.cryptoexchange.marketdata.seeder.client;

import com.cryptoexchange.common.model.Symbol;
import com.cryptoexchange.marketdata.client.binance.config.BinanceProperties;
import com.cryptoexchange.marketdata.seeder.dto.BinanceHistoricalKline;
import com.cryptoexchange.marketdata.seeder.parser.BinanceKlineParser;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Resilient REST client fetching candlestick klines from Binance REST API with rate limit
 * monitoring.
 */
@Component
public class BinanceRestClient {

    private static final Logger log = LoggerFactory.getLogger(BinanceRestClient.class);
    private static final String HEADER_USED_WEIGHT = "x-mbx-used-weight-1m";
    private static final String HEADER_RETRY_AFTER = "retry-after";

    private final BinanceProperties properties;
    private final BinanceKlineParser parser;
    private final HttpClient httpClient;

    public BinanceRestClient(
            BinanceProperties properties, BinanceKlineParser parser, HttpClient httpClient) {
        this.properties = Objects.requireNonNull(properties, "properties must not be null");
        this.parser = Objects.requireNonNull(parser, "parser must not be null");
        this.httpClient = Objects.requireNonNull(httpClient, "httpClient must not be null");
    }

    /**
     * Fetches historical 1-minute klines from Binance {@code GET /api/v3/klines}.
     *
     * @param symbol canonical symbol
     * @param startTime window start time (inclusive)
     * @param endTime window end time (inclusive)
     * @param limit maximum items to return (up to 1000)
     * @return list of parsed klines
     */
    public List<BinanceHistoricalKline> fetchKlines(
            Symbol symbol, Instant startTime, Instant endTime, int limit) {
        Objects.requireNonNull(symbol, "symbol must not be null");
        Objects.requireNonNull(startTime, "startTime must not be null");
        Objects.requireNonNull(endTime, "endTime must not be null");

        String binanceSymbol = BinanceProperties.toRestSymbol(symbol.value());
        int cappedLimit = Math.min(Math.max(limit, 1), 1000);

        String baseUrl = properties.getRestBaseUrl();
        if (baseUrl.endsWith("/")) {
            baseUrl = baseUrl.substring(0, baseUrl.length() - 1);
        }

        String uriString =
                String.format(
                        "%s/api/v3/klines?symbol=%s&interval=1m&startTime=%d&endTime=%d&limit=%d",
                        baseUrl,
                        binanceSymbol,
                        startTime.toEpochMilli(),
                        endTime.toEpochMilli(),
                        cappedLimit);

        HttpRequest request =
                HttpRequest.newBuilder()
                        .uri(URI.create(uriString))
                        .timeout(Duration.ofSeconds(15))
                        .header("Accept", "application/json")
                        .GET()
                        .build();

        for (int attempt = 0; attempt < 3; attempt++) {
            try {
                HttpResponse<String> response =
                        httpClient.send(request, HttpResponse.BodyHandlers.ofString());
                handleRateLimitAndThrottling(response);

                int status = response.statusCode();
                if (status == 200) {
                    return parser.parseKlines(response.body());
                }

                if (status == 429) {
                    long waitSeconds = extractRetryAfterSeconds(response).orElse(60L);
                    log.warn(
                            "Binance 429 Too Many Requests received (attempt {}/3). Backing off for {} seconds.",
                            attempt + 1,
                            waitSeconds);
                    sleepMillis(waitSeconds * 1000L);
                    if (attempt < 2) {
                        continue;
                    }
                    throw new IllegalStateException(
                            "Binance rate limit 429 encountered, retries exhausted");
                }

                if (status >= 500) {
                    log.warn(
                            "Binance 5xx server error HTTP {} (attempt {}/3). Retrying...",
                            status,
                            attempt + 1);
                    sleepMillis(500L * (attempt + 1));
                    if (attempt < 2) {
                        continue;
                    }
                    throw new IllegalStateException(
                            "Binance REST API server error HTTP "
                                    + status
                                    + ": "
                                    + response.body());
                }

                if (status == 418) {
                    log.error(
                            "Binance IP ban (HTTP 418) encountered! Response: {}", response.body());
                    throw new IllegalStateException(
                            "Binance IP ban 418 encountered: " + response.body());
                }

                log.error(
                        "Unexpected Binance REST API response HTTP {}: {}",
                        status,
                        response.body());
                throw new IllegalStateException(
                        "Binance REST API error HTTP " + status + ": " + response.body());

            } catch (IOException e) {
                log.error("I/O error communicating with Binance REST API: {}", e.getMessage(), e);
                throw new IllegalStateException("I/O error fetching Binance klines", e);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(
                        "Thread interrupted while fetching Binance klines", e);
            }
        }
        throw new IllegalStateException("Failed to fetch klines from Binance: retries exhausted");
    }

    private void handleRateLimitAndThrottling(HttpResponse<?> response) {
        BinanceProperties.SeedProperties seed = properties.getSeed();
        Optional<String> weightHeader = response.headers().firstValue(HEADER_USED_WEIGHT);
        if (weightHeader.isPresent()) {
            try {
                int usedWeight = Integer.parseInt(weightHeader.get().trim());
                int threshold = seed.getRateLimitWeightThreshold();
                if (usedWeight >= threshold) {
                    long sleepMs = computeMillisUntilNextMinute();
                    log.warn(
                            "Binance used weight {} reached threshold {}. Throttling for {} ms until minute reset.",
                            usedWeight,
                            threshold,
                            sleepMs);
                    sleepMillis(sleepMs);
                    return;
                }
            } catch (NumberFormatException e) {
                log.debug("Unable to parse used weight header: {}", weightHeader.get());
            }
        }

        // Standard pacing delay between consecutive requests
        Duration pacingDelay = seed.getPacingDelay();
        if (pacingDelay != null && !pacingDelay.isZero() && !pacingDelay.isNegative()) {
            sleepMillis(pacingDelay.toMillis());
        }
    }

    private Optional<Long> extractRetryAfterSeconds(HttpResponse<?> response) {
        return response.headers()
                .firstValue(HEADER_RETRY_AFTER)
                .flatMap(
                        val -> {
                            try {
                                return Optional.of(Long.parseLong(val.trim()));
                            } catch (NumberFormatException e) {
                                return Optional.empty();
                            }
                        });
    }

    private long computeMillisUntilNextMinute() {
        long current = System.currentTimeMillis();
        return 60_000L - (current % 60_000L) + 1000L;
    }

    private void sleepMillis(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Sleep interrupted", e);
        }
    }
}
