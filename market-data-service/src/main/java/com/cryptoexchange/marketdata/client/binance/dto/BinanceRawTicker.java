package com.cryptoexchange.marketdata.client.binance.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.math.BigDecimal;

/** Raw 24-hour ticker payload from Binance {@code <symbol>@ticker} stream. */
@JsonIgnoreProperties(ignoreUnknown = true)
public record BinanceRawTicker(
        @JsonProperty("e") String eventType,
        @JsonProperty("E") long eventTime,
        @JsonProperty("s") String symbol,
        @JsonProperty("c") BigDecimal lastPrice,
        @JsonProperty("p") BigDecimal priceChange,
        @JsonProperty("P") BigDecimal priceChangePercent,
        @JsonProperty("h") BigDecimal highPrice,
        @JsonProperty("l") BigDecimal lowPrice,
        @JsonProperty("v") BigDecimal volume,
        @JsonProperty("q") BigDecimal quoteVolume,
        @JsonProperty("b") BigDecimal bestBid,
        @JsonProperty("a") BigDecimal bestAsk) {}
