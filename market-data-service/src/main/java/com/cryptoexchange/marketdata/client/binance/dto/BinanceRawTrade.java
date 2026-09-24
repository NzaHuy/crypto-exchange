package com.cryptoexchange.marketdata.client.binance.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.math.BigDecimal;

/** Raw trade payload from Binance {@code <symbol>@trade} stream. */
@JsonIgnoreProperties(ignoreUnknown = true)
public record BinanceRawTrade(
        @JsonProperty("e") String eventType,
        @JsonProperty("E") long eventTime,
        @JsonProperty("s") String symbol,
        @JsonProperty("t") long tradeId,
        @JsonProperty("p") BigDecimal price,
        @JsonProperty("q") BigDecimal quantity,
        @JsonProperty("T") long tradeTime,
        @JsonProperty("m") boolean isBuyerMaker,
        @JsonProperty("M") boolean isBestPriceMatch) {}
