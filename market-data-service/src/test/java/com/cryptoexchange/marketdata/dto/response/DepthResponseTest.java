package com.cryptoexchange.marketdata.dto.response;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class DepthResponseTest {

    @Test
    @DisplayName("Should defensively copy bids and asks to enforce immutability")
    void constructor_defensiveCopy_enforcesImmutability() {
        List<String> mutableBid = new ArrayList<>(List.of("65000.00", "1.25"));
        List<List<String>> mutableBids = new ArrayList<>(List.of(mutableBid));
        List<List<String>> mutableAsks = new ArrayList<>(List.of(List.of("65001.00", "0.75")));

        DepthResponse response = new DepthResponse(mutableBids, mutableAsks, 42L);

        mutableBid.set(0, "0.00");
        mutableBids.clear();
        mutableAsks.clear();

        assertThat(response.lastUpdateId()).isEqualTo(42L);
        assertThat(response.bids()).containsExactly(List.of("65000.00", "1.25"));
        assertThat(response.asks()).containsExactly(List.of("65001.00", "0.75"));
        assertThatThrownBy(() -> response.bids().add(List.of("1", "1")))
                .isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> response.asks().add(List.of("1", "1")))
                .isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    @DisplayName("Should reject null bids, asks, or invalid price-quantity pair sizes")
    void constructor_invalidArguments_throwsException() {
        assertThatThrownBy(() -> new DepthResponse(null, List.of(), 1L))
                .isInstanceOf(NullPointerException.class)
                .hasMessageContaining("bids must not be null");

        assertThatThrownBy(() -> new DepthResponse(List.of(), null, 1L))
                .isInstanceOf(NullPointerException.class)
                .hasMessageContaining("asks must not be null");

        List<List<String>> bidsWithNull = new ArrayList<>();
        bidsWithNull.add(null);
        assertThatThrownBy(() -> new DepthResponse(bidsWithNull, List.of(), 1L))
                .isInstanceOf(NullPointerException.class)
                .hasMessageContaining("bid pair must not be null");

        assertThatThrownBy(() -> new DepthResponse(List.of(List.of("65000.00")), List.of(), 1L))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("bid level must have [price, quantity] pair");

        assertThatThrownBy(
                        () ->
                                new DepthResponse(
                                        List.of(),
                                        List.of(List.of("65001.00", "1.0", "extra")),
                                        1L))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("ask level must have [price, quantity] pair");
    }
}
