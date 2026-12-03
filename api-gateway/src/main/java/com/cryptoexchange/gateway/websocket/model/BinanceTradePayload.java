package com.cryptoexchange.gateway.websocket.model;

import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * Public trade payload matching Binance {@code <symbol>@trade} stream schema.
 *
 * <p>In accordance with {@code CONTEXT.md}, sensitive trader identities, order identifiers, and fee
 * breakdowns are strictly omitted to maintain privacy on public broadcast channels.
 *
 * @param eventType event type identifier ("trade")
 * @param eventTime event occurrence timestamp in milliseconds
 * @param symbol normalized trading pair symbol without delimiters (e.g. "BTCUSDT")
 * @param tradeId monotonic trade sequence identifier
 * @param price execution price formatted as string
 * @param quantity execution quantity formatted as string
 * @param tradeTime execution timestamp in milliseconds
 * @param isBuyerMaker true if the liquidity maker is the buyer (buyer is maker)
 * @param isBestPriceMatch true if matched at best price
 */
public record BinanceTradePayload(
        @JsonProperty("e") String eventType,
        @JsonProperty("E") long eventTime,
        @JsonProperty("s") String symbol,
        @JsonProperty("t") long tradeId,
        @JsonProperty("p") String price,
        @JsonProperty("q") String quantity,
        @JsonProperty("T") long tradeTime,
        @JsonProperty("m") boolean isBuyerMaker,
        @JsonProperty("M") boolean isBestPriceMatch) {}
