package com.cryptoexchange.marketdata.client.binance.config;

import com.cryptoexchange.common.model.Symbol;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** Configuration properties for the Binance WebSocket client. */
@ConfigurationProperties(prefix = "marketdata.binance")
public class BinanceProperties {

    private String wsBaseUrl = "wss://stream.binance.com:9443";
    private String restBaseUrl = "https://api.binance.com";
    private List<String> symbols = List.of("BTC_USDT", "ETH_USDT");
    private List<String> streams =
            new ArrayList<>(
                    List.of(
                            "trade",
                            "kline_1m",
                            "kline_5m",
                            "kline_15m",
                            "kline_1h",
                            "kline_4h",
                            "kline_1d",
                            "ticker",
                            "depth20@100ms"));
    private Duration rolloverInterval = Duration.ofMinutes(1430); // 23h 50m
    private Duration watchdogTimeout = Duration.ofMinutes(3);
    private ReconnectProperties reconnect = new ReconnectProperties();
    private SeedProperties seed = new SeedProperties();

    public String getWsBaseUrl() {
        return wsBaseUrl;
    }

    public void setWsBaseUrl(String wsBaseUrl) {
        this.wsBaseUrl = wsBaseUrl;
    }

    public String getRestBaseUrl() {
        return restBaseUrl;
    }

    public void setRestBaseUrl(String restBaseUrl) {
        this.restBaseUrl = restBaseUrl;
    }

    public SeedProperties getSeed() {
        return new SeedProperties(this.seed);
    }

    public void setSeed(SeedProperties seed) {
        this.seed = new SeedProperties(seed);
    }

    public List<String> getSymbols() {
        return symbols != null ? symbols : List.of();
    }

    public void setSymbols(List<String> symbols) {
        if (symbols == null) {
            this.symbols = List.of();
        } else {
            List<String> list = new ArrayList<>();
            for (String s : symbols) {
                if (s != null) {
                    list.add(s);
                }
            }
            this.symbols = Collections.unmodifiableList(list);
        }
    }

    public List<String> getStreams() {
        return streams != null ? List.copyOf(streams) : List.of();
    }

    public void setStreams(List<String> streams) {
        this.streams = streams != null ? new ArrayList<>(streams) : new ArrayList<>();
    }

    public Duration getRolloverInterval() {
        return rolloverInterval;
    }

    public void setRolloverInterval(Duration rolloverInterval) {
        this.rolloverInterval = rolloverInterval;
    }

    public Duration getWatchdogTimeout() {
        return watchdogTimeout;
    }

    public void setWatchdogTimeout(Duration watchdogTimeout) {
        this.watchdogTimeout = watchdogTimeout;
    }

    public ReconnectProperties getReconnect() {
        return new ReconnectProperties(this.reconnect);
    }

    public void setReconnect(ReconnectProperties reconnect) {
        this.reconnect = new ReconnectProperties(reconnect);
    }

    /**
     * Converts a raw or formatted symbol (e.g. "BTC_USDT" or "btcusdt") into Binance wire format
     * (lowercase, no separator, e.g. "btcusdt").
     */
    public static String toWireSymbol(String rawSymbol) {
        if (rawSymbol == null || rawSymbol.isBlank()) {
            return "";
        }
        return rawSymbol.trim().replace("_", "").toLowerCase();
    }

    /**
     * Converts a raw or formatted symbol (e.g. "BTC_USDT" or "btcusdt") into Binance REST format
     * (uppercase, no separator, e.g. "BTCUSDT").
     */
    public static String toRestSymbol(String rawSymbol) {
        if (rawSymbol == null || rawSymbol.isBlank()) {
            return "";
        }
        return rawSymbol.trim().replace("_", "").toUpperCase(Locale.ROOT);
    }

    private static String validateAndNormalize(String rawSymbol) {
        String canonicalStr = rawSymbol.trim().toUpperCase();
        if (!canonicalStr.contains("_")) {
            throw new IllegalArgumentException(
                    "Configured symbol '"
                            + rawSymbol
                            + "' is invalid. Symbols must be in canonical 'BASE_QUOTE' format (e.g. 'BTC_USDT').");
        }
        return canonicalStr;
    }

    /**
     * Builds a map from Binance wire format (both lowercase and uppercase, e.g. btcusdt, BTCUSDT)
     * to canonical {@link Symbol} (e.g. BTC_USDT).
     */
    public Map<String, Symbol> getSymbolLookupMap() {
        Map<String, Symbol> map = new HashMap<>();
        for (String raw : getSymbols()) {
            if (raw == null || raw.isBlank()) {
                continue;
            }
            String canonicalStr = validateAndNormalize(raw);
            Symbol symbol = Symbol.of(canonicalStr);
            String binanceFormat = toWireSymbol(canonicalStr);
            map.put(binanceFormat, symbol);
            map.put(binanceFormat.toUpperCase(), symbol);
        }
        return Collections.unmodifiableMap(map);
    }

    /**
     * Constructs the combined stream URL query string from configured symbols and stream types.
     *
     * <p>Example output: {@code
     * wss://stream.binance.com:9443/stream?streams=btcusdt@trade/btcusdt@kline_1m}
     */
    public String buildCombinedStreamUrl() {
        String base = wsBaseUrl != null ? wsBaseUrl.trim() : "wss://stream.binance.com:9443";
        if (base.endsWith("/")) {
            base = base.substring(0, base.length() - 1);
        }

        List<String> combined = new ArrayList<>();
        for (String rawSymbol : getSymbols()) {
            if (rawSymbol == null || rawSymbol.isBlank()) {
                continue;
            }
            String canonicalStr = validateAndNormalize(rawSymbol);
            String wireSymbol = toWireSymbol(canonicalStr);
            for (String stream : getStreams()) {
                if (stream != null && !stream.isBlank()) {
                    combined.add(wireSymbol + "@" + stream.trim());
                }
            }
        }

        if (combined.isEmpty()) {
            return base + "/stream";
        }

        return base + "/stream?streams=" + String.join("/", combined);
    }

    public static class ReconnectProperties {
        private Duration initialBackoff = Duration.ofSeconds(1);
        private double multiplier = 2.0;
        private Duration maxBackoff = Duration.ofSeconds(30);
        private Duration healthyThreshold = Duration.ofSeconds(60);

        public ReconnectProperties() {}

        public ReconnectProperties(ReconnectProperties other) {
            if (other != null) {
                this.initialBackoff = other.initialBackoff;
                this.multiplier = other.multiplier;
                this.maxBackoff = other.maxBackoff;
                this.healthyThreshold = other.healthyThreshold;
            }
        }

        public Duration getInitialBackoff() {
            return initialBackoff;
        }

        public void setInitialBackoff(Duration initialBackoff) {
            this.initialBackoff = initialBackoff;
        }

        public double getMultiplier() {
            return multiplier;
        }

        public void setMultiplier(double multiplier) {
            this.multiplier = multiplier;
        }

        public Duration getMaxBackoff() {
            return maxBackoff;
        }

        public void setMaxBackoff(Duration maxBackoff) {
            this.maxBackoff = maxBackoff;
        }

        public Duration getHealthyThreshold() {
            return healthyThreshold;
        }

        public void setHealthyThreshold(Duration healthyThreshold) {
            this.healthyThreshold = healthyThreshold;
        }
    }

    public static class SeedProperties {
        private boolean enabled = true;
        private int days = 30;
        private int batchSize = 1000;
        private Duration pacingDelay = Duration.ofMillis(100);
        private int rateLimitWeightThreshold = 5000;

        public SeedProperties() {}

        public SeedProperties(SeedProperties other) {
            if (other != null) {
                this.enabled = other.enabled;
                this.days = other.days;
                this.batchSize = other.batchSize;
                this.pacingDelay = other.pacingDelay;
                this.rateLimitWeightThreshold = other.rateLimitWeightThreshold;
            }
        }

        public boolean isEnabled() {
            return enabled;
        }

        public void setEnabled(boolean enabled) {
            this.enabled = enabled;
        }

        public int getDays() {
            return days;
        }

        public void setDays(int days) {
            this.days = days;
        }

        public int getBatchSize() {
            return batchSize;
        }

        public void setBatchSize(int batchSize) {
            this.batchSize = batchSize;
        }

        public Duration getPacingDelay() {
            return pacingDelay;
        }

        public void setPacingDelay(Duration pacingDelay) {
            this.pacingDelay = pacingDelay;
        }

        public int getRateLimitWeightThreshold() {
            return rateLimitWeightThreshold;
        }

        public void setRateLimitWeightThreshold(int rateLimitWeightThreshold) {
            this.rateLimitWeightThreshold = rateLimitWeightThreshold;
        }
    }
}
