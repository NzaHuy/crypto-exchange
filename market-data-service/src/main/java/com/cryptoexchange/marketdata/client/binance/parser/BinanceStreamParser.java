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
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Parses raw JSON frames from Binance Combined WebSocket streams and dispatches normalized events.
 */
@Component
public class BinanceStreamParser {

    private static final Logger log = LoggerFactory.getLogger(BinanceStreamParser.class);

    private final ObjectMapper objectMapper;
    private final BinanceProperties properties;

    public BinanceStreamParser(ObjectMapper objectMapper, BinanceProperties properties) {
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper cannot be null");
        this.properties = Objects.requireNonNull(properties, "properties cannot be null");
    }

    /**
     * Parses the inbound WebSocket text payload and dispatches to the listener.
     *
     * @param payload inbound text frame
     * @param listener market data stream listener
     */
    public void parseAndDispatch(String payload, MarketDataStreamListener listener) {
        if (payload == null || payload.isBlank()) {
            return;
        }

        try {
            JsonNode rootNode = objectMapper.readTree(payload);

            if (rootNode.has("error")) {
                log.error("Binance WebSocket stream error payload: {}", payload);
                return;
            }

            if (!rootNode.has("stream") || !rootNode.has("data")) {
                log.debug("Binance control frame received: {}", payload);
                return;
            }

            String stream = rootNode.get("stream").asText();
            JsonNode dataNode = rootNode.get("data");

            int separatorIdx = stream.indexOf('@');
            if (separatorIdx == -1) {
                log.warn("Invalid stream name format: {}", stream);
                return;
            }

            String wireSymbol = stream.substring(0, separatorIdx);
            String streamType = stream.substring(separatorIdx + 1);

            Map<String, Symbol> symbolMap = properties.getSymbolLookupMap();
            Symbol symbol = symbolMap.get(wireSymbol.toLowerCase());
            if (symbol == null) {
                symbol = symbolMap.get(wireSymbol.toUpperCase());
            }

            if (symbol == null) {
                log.warn(
                        "Ignoring stream for unconfigured or unmapped symbol '{}' in stream '{}'",
                        wireSymbol,
                        stream);
                return;
            }

            if (streamType.equals("trade")) {
                parseTrade(dataNode, symbol, listener);
            } else if (streamType.startsWith("kline")) {
                parseKline(dataNode, symbol, listener);
            } else if (streamType.equals("ticker")) {
                parseTicker(dataNode, symbol, listener);
            } else if (streamType.startsWith("depth")) {
                parseDepth(dataNode, symbol, listener);
            } else {
                log.debug("Unhandled stream type '{}' for symbol '{}'", streamType, symbol);
            }
        } catch (Exception e) {
            log.warn(
                    "Failed to parse Binance WebSocket frame: payload='{}', error={}",
                    payload,
                    e.getMessage());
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

    private void parseKline(JsonNode dataNode, Symbol symbol, MarketDataStreamListener listener)
            throws Exception {
        BinanceRawKline raw = objectMapper.treeToValue(dataNode, BinanceRawKline.class);
        BinanceRawKlineDetail k = raw.kline();
        if (k == null) {
            return;
        }

        CandleInterval interval;
        try {
            interval = CandleInterval.fromCode(k.interval());
        } catch (IllegalArgumentException e) {
            log.warn(
                    "Skipping kline with unsupported interval '{}': {}",
                    k.interval(),
                    e.getMessage());
            return;
        }

        ReferenceCandle candle =
                new ReferenceCandle(
                        symbol,
                        interval,
                        Instant.ofEpochMilli(k.openTime()),
                        Instant.ofEpochMilli(k.closeTime()),
                        k.open(),
                        k.high(),
                        k.low(),
                        k.close(),
                        k.volume(),
                        k.isClosed());
        listener.onCandle(candle);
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
