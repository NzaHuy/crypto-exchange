package com.cryptoexchange.marketdata.client.binance.config;

import com.cryptoexchange.common.model.Symbol;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** Configuration properties for the Binance WebSocket client. */
@ConfigurationProperties(prefix = "marketdata.binance")
public class BinanceProperties {

    private String wsBaseUrl = "wss://stream.binance.com:9443";
    private List<String> symbols = new ArrayList<>(List.of("BTC_USDT", "ETH_USDT"));
    private List<String> streams =
            new ArrayList<>(List.of("trade", "kline_1m", "ticker", "depth20@100ms"));
    private Duration rolloverInterval = Duration.ofMinutes(1430); // 23h 50m
    private Duration watchdogTimeout = Duration.ofMinutes(3);
    private ReconnectProperties reconnect = new ReconnectProperties();

    public String getWsBaseUrl() {
        return wsBaseUrl;
    }

    public void setWsBaseUrl(String wsBaseUrl) {
        this.wsBaseUrl = wsBaseUrl;
    }

    public List<String> getSymbols() {
        return symbols != null ? new ArrayList<>(symbols) : new ArrayList<>();
    }

    public void setSymbols(List<String> symbols) {
        this.symbols = symbols != null ? new ArrayList<>(symbols) : new ArrayList<>();
    }

    public List<String> getStreams() {
        return streams != null ? new ArrayList<>(streams) : new ArrayList<>();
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
     * Builds a map from Binance wire format (both lowercase and uppercase, e.g. btcusdt, BTCUSDT)
     * to canonical {@link Symbol} (e.g. BTC_USDT).
     */
    public Map<String, Symbol> getSymbolLookupMap() {
        Map<String, Symbol> map = new HashMap<>();
        for (String raw : getSymbols()) {
            if (raw == null || raw.isBlank()) {
                continue;
            }
            String canonicalStr = raw.trim().toUpperCase();
            if (!canonicalStr.contains("_")) {
                throw new IllegalArgumentException(
                        "Configured symbol '"
                                + raw
                                + "' is invalid. Symbols must be in canonical 'BASE_QUOTE' format (e.g. 'BTC_USDT').");
            }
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
            String canonicalStr = rawSymbol.trim().toUpperCase();
            if (!canonicalStr.contains("_")) {
                throw new IllegalArgumentException(
                        "Configured symbol '"
                                + rawSymbol
                                + "' is invalid. Symbols must be in canonical 'BASE_QUOTE' format (e.g. 'BTC_USDT').");
            }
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
}
