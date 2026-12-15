package com.cryptoexchange.gateway.websocket.model;

import com.fasterxml.jackson.annotation.JsonProperty;

/** Public kline update containing OHLCV data and the candle's closed status. */
public record BinanceKlinePayload(
        @JsonProperty("e") String eventType,
        @JsonProperty("E") long eventTime,
        @JsonProperty("s") String symbol,
        @JsonProperty("k") Candle candle) {

    public record Candle(
            @JsonProperty("t") long openTime,
            @JsonProperty("T") long closeTime,
            @JsonProperty("s") String symbol,
            @JsonProperty("i") String interval,
            @JsonProperty("o") String open,
            @JsonProperty("h") String high,
            @JsonProperty("l") String low,
            @JsonProperty("c") String close,
            @JsonProperty("v") String volume,
            @JsonProperty("x") boolean closed) {}
}
