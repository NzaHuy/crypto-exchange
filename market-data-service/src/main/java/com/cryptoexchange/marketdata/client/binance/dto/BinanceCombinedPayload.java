package com.cryptoexchange.marketdata.client.binance.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * Top-level wrapper for Binance Combined WebSocket stream frames.
 *
 * <p>Example: {@code {"stream":"btcusdt@trade","data":{...}}}
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record BinanceCombinedPayload(
        @JsonProperty("stream") String stream, @JsonProperty("data") JsonNode data) {}
