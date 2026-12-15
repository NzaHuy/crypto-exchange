package com.cryptoexchange.marketdata.client.binance.parser;

import com.cryptoexchange.common.enums.CandleInterval;
import com.cryptoexchange.common.enums.OrderSide;
import com.cryptoexchange.common.model.Symbol;
import com.cryptoexchange.marketdata.client.binance.config.BinanceProperties;
import com.cryptoexchange.marketdata.client.binance.dto.BinanceRawDepth;
import com.cryptoexchange.marketdata.client.binance.dto.BinanceRawKline;
import com.cryptoexchange.marketdata.client.binance.dto.BinanceRawKlineDetail;
import com.cryptoexchange.marketdata.client.binance.dto.BinanceRawTicker;
import com.cryptoexchange.marketdata.client.binance.dto.BinanceRawTrade;
import com.cryptoexchange.marketdata.domain.reference.PriceLevel;
import com.cryptoexchange.marketdata.domain.reference.ReferenceCandle;
import com.cryptoexchange.marketdata.domain.reference.ReferenceOrderBook;
import com.cryptoexchange.marketdata.domain.reference.ReferenceTicker;
import com.cryptoexchange.marketdata.domain.reference.ReferenceTrade;
import com.cryptoexchange.marketdata.port.MarketDataStreamListener;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.annotation.PostConstruct;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * Parses raw JSON frames from Binance Combined WebSocket streams and dispatches normalized events.
 */
@Component
public class BinanceStreamParser {

    private static final Logger log = LoggerFactory.getLogger(BinanceStreamParser.class);
    private static final long MAX_FUTURE_TIMESTAMP_SKEW_MS = 300_000L; // 5 minutes tolerance

    private final ObjectMapper objectMapper;

    /**
     * Cached mapping from wire format (lower and upper) to canonical {@link Symbol}. Initialized
     * once at startup. To add new symbols, restart the service.
     */
    private final Map<String, Symbol> cachedSymbolMap;

    private final Counter parseErrorCounter;

    @Autowired
    public BinanceStreamParser(
            ObjectMapper objectMapper,
            BinanceProperties properties,
            @Autowired(required = false) MeterRegistry meterRegistry) {
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper cannot be null");
        Objects.requireNonNull(properties, "properties cannot be null");
        this.cachedSymbolMap = properties.getSymbolLookupMap();
        this.parseErrorCounter =
                meterRegistry != null
                        ? Counter.builder("marketdata.binance.parse.errors")
                                .description("Count of failed Binance WebSocket frame parses")
                                .register(meterRegistry)
                        : null;
    }

    public BinanceStreamParser(ObjectMapper objectMapper, BinanceProperties properties) {
        this(objectMapper, properties, null);
    }

    @PostConstruct
    void logConfiguredSymbols() {
        log.info(
                "Initialized BinanceStreamParser with mapped symbols: {}",
                cachedSymbolMap.values().stream().distinct().toList());
    }

    /**
     * Parses the inbound WebSocket text payload and dispatches to the listener.
     *
     * @param payload inbound text frame
     * @param listener market data stream listener
     * @return true if a domain event was successfully parsed and dispatched, false otherwise
     */
    public boolean parseAndDispatch(String payload, MarketDataStreamListener listener) {
        if (payload == null || payload.isBlank()) {
            return false;
        }

        try {
            JsonNode rootNode = objectMapper.readTree(payload);

            if (rootNode.has("error")) {
                log.error("Binance WebSocket stream error payload: {}", payload);
                incrementErrorMetric();
                return false;
            }

            if (!rootNode.has("stream") || !rootNode.has("data")) {
                log.debug("Binance control frame received: {}", payload);
                return false;
            }

            String stream = rootNode.get("stream").asText();
            JsonNode dataNode = rootNode.get("data");

            int separatorIdx = stream.indexOf('@');
            if (separatorIdx == -1) {
                log.warn("Invalid stream name format: {}", stream);
                incrementErrorMetric();
                return false;
            }

            Symbol symbol = resolveSymbol(stream);
            if (symbol == null) {
                String wireSymbol = stream.substring(0, separatorIdx);
                log.warn(
                        "Ignoring stream for unconfigured or unmapped symbol '{}' in stream '{}'",
                        wireSymbol,
                        stream);
                return false;
            }

            String streamType = stream.substring(separatorIdx + 1);

            if (streamType.equals("trade")) {
                return parseTrade(dataNode, symbol, listener);
            } else if (streamType.startsWith("kline")) {
                return parseKline(dataNode, symbol, listener);
            } else if (streamType.equals("ticker")) {
                return parseTicker(dataNode, symbol, listener);
            } else if (streamType.startsWith("depth")) {
                return parseDepth(dataNode, symbol, streamType, listener);
            } else {
                log.debug("Unhandled stream type '{}' for symbol '{}'", streamType, symbol);
                return false;
            }
        } catch (Exception e) {
            log.warn(
                    "Failed to parse Binance WebSocket frame: payload='{}', error={}",
                    payload,
                    e.getMessage());
            incrementErrorMetric();
            return false;
        }
    }

    /**
     * Validates that the payload is a well-formed Binance data frame for a configured symbol,
     * without dispatching it to any listener (used as a verification probe during rollover).
     */
    public boolean isValidFrame(String payload) {
        if (payload == null || payload.isBlank()) {
            return false;
        }

        try {
            JsonNode rootNode = objectMapper.readTree(payload);
            if (rootNode.has("error") || !rootNode.has("stream") || !rootNode.has("data")) {
                return false;
            }

            String stream = rootNode.get("stream").asText();
            return resolveSymbol(stream) != null;
        } catch (JsonProcessingException | RuntimeException e) {
            return false;
        }
    }

    private Symbol resolveSymbol(String stream) {
        if (stream == null) {
            return null;
        }
        int separatorIdx = stream.indexOf('@');
        if (separatorIdx == -1) {
            return null;
        }
        String wireSymbol = stream.substring(0, separatorIdx);
        Symbol symbol = cachedSymbolMap.get(wireSymbol.toLowerCase());
        if (symbol == null) {
            symbol = cachedSymbolMap.get(wireSymbol.toUpperCase());
        }
        return symbol;
    }

    private void incrementErrorMetric() {
        if (parseErrorCounter != null) {
            parseErrorCounter.increment();
        }
    }

    private boolean parseTrade(JsonNode dataNode, Symbol symbol, MarketDataStreamListener listener)
            throws Exception {
        BinanceRawTrade raw = objectMapper.treeToValue(dataNode, BinanceRawTrade.class);
        if (!isValidTrade(raw)) {
            log.warn("Dropping invalid Binance trade frame for symbol '{}': {}", symbol, raw);
            incrementErrorMetric();
            return false;
        }
        OrderSide takerSide = raw.isBuyerMaker() ? OrderSide.SELL : OrderSide.BUY;
        ReferenceTrade trade =
                new ReferenceTrade(
                        symbol,
                        raw.price(),
                        raw.quantity(),
                        Instant.ofEpochMilli(raw.tradeTime()),
                        takerSide,
                        String.valueOf(raw.tradeId()));
        listener.onTrade(trade);
        return true;
    }

    private boolean parseKline(JsonNode dataNode, Symbol symbol, MarketDataStreamListener listener)
            throws Exception {
        BinanceRawKline raw = objectMapper.treeToValue(dataNode, BinanceRawKline.class);
        BinanceRawKlineDetail klineDetail = raw.kline();
        if (klineDetail == null) {
            return false;
        }

        CandleInterval interval;
        try {
            interval = CandleInterval.fromCode(klineDetail.interval());
        } catch (IllegalArgumentException e) {
            log.warn(
                    "Skipping kline with unsupported interval '{}': {}",
                    klineDetail.interval(),
                    e.getMessage());
            return false;
        }

        if (!isValidKline(klineDetail)) {
            log.warn(
                    "Dropping invalid Binance kline frame for symbol '{}': {}",
                    symbol,
                    klineDetail);
            incrementErrorMetric();
            return false;
        }

        ReferenceCandle candle =
                new ReferenceCandle(
                        symbol,
                        interval,
                        Instant.ofEpochMilli(klineDetail.openTime()),
                        Instant.ofEpochMilli(klineDetail.closeTime()),
                        klineDetail.open(),
                        klineDetail.high(),
                        klineDetail.low(),
                        klineDetail.close(),
                        klineDetail.volume(),
                        klineDetail.isClosed(),
                        raw.eventTime() > 0
                                ? Instant.ofEpochMilli(raw.eventTime())
                                : Instant.now());
        listener.onCandle(candle);
        return true;
    }

    private boolean parseTicker(JsonNode dataNode, Symbol symbol, MarketDataStreamListener listener)
            throws Exception {
        BinanceRawTicker raw = objectMapper.treeToValue(dataNode, BinanceRawTicker.class);
        if (!isValidTicker(raw)) {
            log.warn("Dropping invalid Binance ticker frame for symbol '{}': {}", symbol, raw);
            incrementErrorMetric();
            return false;
        }
        ReferenceTicker ticker =
                new ReferenceTicker(
                        symbol,
                        raw.lastPrice(),
                        raw.priceChange(),
                        raw.priceChangePercent(),
                        raw.highPrice(),
                        raw.lowPrice(),
                        raw.volume(),
                        raw.quoteVolume(),
                        raw.bestBid(),
                        raw.bestAsk(),
                        Instant.ofEpochMilli(raw.eventTime()));
        listener.onTicker(ticker);
        return true;
    }

    private boolean parseDepth(
            JsonNode dataNode, Symbol symbol, String streamType, MarketDataStreamListener listener)
            throws Exception {
        BinanceRawDepth raw = objectMapper.treeToValue(dataNode, BinanceRawDepth.class);
        if (raw == null || raw.lastUpdateId() <= 0) {
            log.warn("Dropping invalid Binance depth frame for symbol '{}'", symbol);
            incrementErrorMetric();
            return false;
        }
        List<PriceLevel> bids = mapPriceLevels(raw.bids());
        List<PriceLevel> asks = mapPriceLevels(raw.asks());

        int depthLimit =
                switch (streamType.split("@", 2)[0]) {
                    case "depth5" -> 5;
                    case "depth10" -> 10;
                    case "depth20" -> 20;
                    default -> 0;
                };
        ReferenceOrderBook orderBook =
                new ReferenceOrderBook(
                        symbol, raw.lastUpdateId(), bids, asks, Instant.now(), depthLimit);
        listener.onOrderBook(orderBook);
        return true;
    }

    private boolean isValidTrade(BinanceRawTrade raw) {
        if (raw == null || raw.price() == null || raw.quantity() == null) {
            return false;
        }
        if (raw.price().compareTo(BigDecimal.ZERO) <= 0
                || raw.quantity().compareTo(BigDecimal.ZERO) <= 0) {
            return false;
        }
        long now = System.currentTimeMillis();
        return isValidTimestamp(raw.tradeTime(), now);
    }

    private boolean isValidKline(BinanceRawKlineDetail klineDetail) {
        if (klineDetail == null
                || klineDetail.open() == null
                || klineDetail.high() == null
                || klineDetail.low() == null
                || klineDetail.close() == null
                || klineDetail.volume() == null) {
            return false;
        }
        if (klineDetail.open().compareTo(BigDecimal.ZERO) <= 0
                || klineDetail.high().compareTo(BigDecimal.ZERO) <= 0
                || klineDetail.low().compareTo(BigDecimal.ZERO) <= 0
                || klineDetail.close().compareTo(BigDecimal.ZERO) <= 0
                || klineDetail.volume().compareTo(BigDecimal.ZERO) < 0) {
            return false;
        }
        if (!isValidHighLow(klineDetail.high(), klineDetail.low())) {
            return false;
        }
        long now = System.currentTimeMillis();
        return klineDetail.openTime() > 0
                && klineDetail.closeTime() > 0
                && klineDetail.openTime() <= klineDetail.closeTime()
                && isValidTimestamp(klineDetail.openTime(), now);
    }

    private boolean isValidTicker(BinanceRawTicker raw) {
        if (raw == null
                || raw.lastPrice() == null
                || raw.highPrice() == null
                || raw.lowPrice() == null
                || raw.volume() == null) {
            return false;
        }
        if (raw.lastPrice().compareTo(BigDecimal.ZERO) <= 0
                || raw.highPrice().compareTo(BigDecimal.ZERO) < 0
                || raw.lowPrice().compareTo(BigDecimal.ZERO) < 0
                || raw.volume().compareTo(BigDecimal.ZERO) < 0) {
            return false;
        }
        if (!isValidHighLow(raw.highPrice(), raw.lowPrice())) {
            return false;
        }
        long now = System.currentTimeMillis();
        return isValidTimestamp(raw.eventTime(), now);
    }

    private static boolean isValidTimestamp(long timestamp, long now) {
        return timestamp > 0 && timestamp <= now + MAX_FUTURE_TIMESTAMP_SKEW_MS;
    }

    private static boolean isValidHighLow(BigDecimal high, BigDecimal low) {
        return high.compareTo(low) >= 0;
    }

    private List<PriceLevel> mapPriceLevels(List<List<String>> levels) {
        if (levels == null || levels.isEmpty()) {
            return List.of();
        }
        List<PriceLevel> result = new ArrayList<>(levels.size());
        for (List<String> entry : levels) {
            if (entry != null && entry.size() >= 2) {
                try {
                    BigDecimal price = new BigDecimal(entry.get(0));
                    BigDecimal quantity = new BigDecimal(entry.get(1));
                    if (price.compareTo(BigDecimal.ZERO) > 0
                            && quantity.compareTo(BigDecimal.ZERO) >= 0) {
                        result.add(new PriceLevel(price, quantity));
                    } else {
                        log.trace(
                                "Skipping invalid price/quantity level [{}, {}]", price, quantity);
                    }
                } catch (NumberFormatException e) {
                    log.warn("Skipping unparseable price level entry: {}", entry);
                }
            }
        }
        return result;
    }
}
