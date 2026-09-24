package com.cryptoexchange.marketdata.client.binance.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

/** Raw kline stream frame from Binance {@code <symbol>@kline_<interval>} stream. */
@JsonIgnoreProperties(ignoreUnknown = true)
public record BinanceRawKline(
        @JsonProperty("e") String eventType,
        @JsonProperty("E") long eventTime,
        @JsonProperty("s") String symbol,
        @JsonProperty("k") BinanceRawKlineDetail kline) {}
