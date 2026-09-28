package com.cryptoexchange.marketdata.client.binance.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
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

    public BinanceRawDepth {
        bids = bids != null ? List.copyOf(bids) : List.of();
        asks = asks != null ? List.copyOf(asks) : List.of();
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
