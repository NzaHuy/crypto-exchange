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
                parseTrade(dataNode, symbol, listener);
                return true;
            } else if (streamType.startsWith("kline")) {
                return parseKline(dataNode, symbol, listener);
            } else if (streamType.equals("ticker")) {
                parseTicker(dataNode, symbol, listener);
                return true;
            } else if (streamType.startsWith("depth")) {
                parseDepth(dataNode, symbol, listener);
                return true;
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

    private void parseTrade(JsonNode dataNode, Symbol symbol, MarketDataStreamListener listener)
            throws Exception {
        BinanceRawTrade raw = objectMapper.treeToValue(dataNode, BinanceRawTrade.class);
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
                        klineDetail.isClosed());
        listener.onCandle(candle);
        return true;
    }

    private void parseTicker(JsonNode dataNode, Symbol symbol, MarketDataStreamListener listener)
            throws Exception {
        BinanceRawTicker raw = objectMapper.treeToValue(dataNode, BinanceRawTicker.class);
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
    }

    private void parseDepth(JsonNode dataNode, Symbol symbol, MarketDataStreamListener listener)
            throws Exception {
        BinanceRawDepth raw = objectMapper.treeToValue(dataNode, BinanceRawDepth.class);
        List<PriceLevel> bids = mapPriceLevels(raw.bids());
        List<PriceLevel> asks = mapPriceLevels(raw.asks());

        ReferenceOrderBook orderBook =
                new ReferenceOrderBook(symbol, raw.lastUpdateId(), bids, asks, Instant.now());
        listener.onOrderBook(orderBook);
    }

    private List<PriceLevel> mapPriceLevels(List<List<String>> levels) {
        if (levels == null || levels.isEmpty()) {
            return List.of();
        }
        List<PriceLevel> result = new ArrayList<>(levels.size());
        for (List<String> entry : levels) {
            if (entry != null && entry.size() >= 2) {
                result.add(
                        new PriceLevel(new BigDecimal(entry.get(0)), new BigDecimal(entry.get(1))));
            }
        }
        return result;
    }
}
