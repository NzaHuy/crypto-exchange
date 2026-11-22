package com.cryptoexchange.marketdata.seeder.parser;

import com.cryptoexchange.marketdata.seeder.dto.BinanceHistoricalKline;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Parses raw JSON responses from Binance REST API {@code GET /api/v3/klines} into immutable domain
 * objects.
 */
@Component
public class BinanceKlineParser {

    private static final Logger log = LoggerFactory.getLogger(BinanceKlineParser.class);
    private static final int MIN_KLINE_ELEMENTS = 9;

    private final ObjectMapper objectMapper;

    public BinanceKlineParser(ObjectMapper objectMapper) {
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper must not be null");
    }

    /**
     * Parses a Binance klines JSON array string into a list of {@link BinanceHistoricalKline}.
     *
     * @param json raw response body
     * @return list of parsed klines, empty if input is empty or contains no records
     * @throws IllegalArgumentException if json is invalid or fails schema/financial validations
     */
    public List<BinanceHistoricalKline> parseKlines(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }

        try {
            JsonNode root = objectMapper.readTree(json);
            if (!root.isArray()) {
                throw new IllegalArgumentException(
                        "Expected Binance klines response to be a JSON array, but got: "
                                + root.getNodeType());
            }

            List<BinanceHistoricalKline> result = new ArrayList<>(root.size());
            for (int i = 0; i < root.size(); i++) {
                JsonNode klineNode = root.get(i);
                if (!klineNode.isArray() || klineNode.size() < MIN_KLINE_ELEMENTS) {
                    throw new IllegalArgumentException(
                            "Invalid kline element at index "
                                    + i
                                    + ": expected array with >= "
                                    + MIN_KLINE_ELEMENTS
                                    + " items");
                }
                result.add(parseSingleKline(klineNode));
            }
            return List.copyOf(result);
        } catch (JsonProcessingException e) {
            log.error("Failed to parse Binance klines JSON", e);
            throw new IllegalArgumentException("Malformed JSON payload for Binance klines", e);
        }
    }

    private BinanceHistoricalKline parseSingleKline(JsonNode node) {
        long openTimeMs = node.get(0).asLong();
        BigDecimal openPrice = new BigDecimal(node.get(1).asText().trim());
        BigDecimal highPrice = new BigDecimal(node.get(2).asText().trim());
        BigDecimal lowPrice = new BigDecimal(node.get(3).asText().trim());
        BigDecimal closePrice = new BigDecimal(node.get(4).asText().trim());
        BigDecimal volume = new BigDecimal(node.get(5).asText().trim());
        long closeTimeMs = node.get(6).asLong();
        BigDecimal quoteVolume = new BigDecimal(node.get(7).asText().trim());
        long tradeCount = node.get(8).asLong();

        return new BinanceHistoricalKline(
                Instant.ofEpochMilli(openTimeMs),
                openPrice,
                highPrice,
                lowPrice,
                closePrice,
                volume,
                Instant.ofEpochMilli(closeTimeMs),
                quoteVolume,
                tradeCount);
    }
}
