package com.cryptoexchange.marketdata.client.binance.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Raw order book partial depth payload from Binance {@code <symbol>@depth<levels>} stream. Note:
 * Binance does not include the symbol in this payload; it is extracted from the stream name.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record BinanceRawDepth(
        @JsonProperty("lastUpdateId") long lastUpdateId,
        @JsonProperty("bids") List<List<String>> bids,
        @JsonProperty("asks") List<List<String>> asks) {

    public BinanceRawDepth(
            @JsonProperty("lastUpdateId") long lastUpdateId,
            @JsonProperty("bids") List<List<String>> bids,
            @JsonProperty("asks") List<List<String>> asks) {
        this.lastUpdateId = lastUpdateId;
        this.bids = bids != null ? Collections.unmodifiableList(new ArrayList<>(bids)) : List.of();
        this.asks = asks != null ? Collections.unmodifiableList(new ArrayList<>(asks)) : List.of();
    }

    @Override
    public List<List<String>> bids() {
        return Collections.unmodifiableList(bids);
    }

    @Override
    public List<List<String>> asks() {
        return Collections.unmodifiableList(asks);
    }
}
