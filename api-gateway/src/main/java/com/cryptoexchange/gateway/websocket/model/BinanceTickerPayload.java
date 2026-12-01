package com.cryptoexchange.gateway.websocket.model;

import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * Public 24-hour ticker payload matching Binance {@code <symbol>@ticker} stream schema.
 *
 * @param eventType event type identifier ("24hrTicker")
 * @param eventTime event occurrence timestamp in milliseconds
 * @param symbol normalized trading pair symbol without delimiters (e.g. "BTCUSDT")
 * @param lastPrice latest trade price
 * @param openPrice 24-hour open price
 * @param priceChange price change over last 24 hours
 * @param priceChangePercent percentage price change over last 24 hours
 * @param highPrice 24-hour rolling high price
 * @param lowPrice 24-hour rolling low price
 * @param volume 24-hour rolling base asset volume
 * @param quoteVolume 24-hour rolling quote asset volume
 */
public record BinanceTickerPayload(
        @JsonProperty("e") String eventType,
        @JsonProperty("E") long eventTime,
        @JsonProperty("s") String symbol,
        @JsonProperty("c") String lastPrice,
        @JsonProperty("o") String openPrice,
        @JsonProperty("p") String priceChange,
        @JsonProperty("P") String priceChangePercent,
        @JsonProperty("h") String highPrice,
        @JsonProperty("l") String lowPrice,
        @JsonProperty("v") String volume,
        @JsonProperty("q") String quoteVolume) {}
