package com.cryptoexchange.common.model;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class AssetTest {

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    @DisplayName("Asset accepts valid 2-10 uppercase alphanumeric codes")
    void shouldAcceptValidAssetCodes() {
        Asset btc = Asset.of("BTC");
        assertThat(btc.code()).isEqualTo("BTC");
        assertThat(btc.toString()).isEqualTo("BTC");

        Asset usdt = new Asset("USDT");
        assertThat(usdt.code()).isEqualTo("USDT");

        Asset pepe = Asset.of("1000PEPE");
        assertThat(pepe.code()).isEqualTo("1000PEPE");

        assertThat(Asset.of(null)).isNull();
    }

    @Test
    @DisplayName("Asset rejects invalid formats")
    void shouldRejectInvalidAssetCodes() {
        assertThatThrownBy(() -> new Asset(null))
                .isInstanceOf(NullPointerException.class)
                .hasMessageContaining("Asset code must not be null");

        assertThatThrownBy(() -> new Asset(""))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Invalid asset code format");

        assertThatThrownBy(() -> new Asset("A"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Invalid asset code format");

        assertThatThrownBy(() -> new Asset("btc"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Invalid asset code format");

        assertThatThrownBy(() -> new Asset("BTC-USDT"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Invalid asset code format");

        assertThatThrownBy(() -> new Asset("VERYLONGASSETCODE"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Invalid asset code format");
    }

    @Test
    @DisplayName("Asset serializes and deserializes as plain JSON string")
    void shouldSerializeAndDeserializeAsJsonString() throws Exception {
        Asset btc = Asset.of("BTC");
        String json = objectMapper.writeValueAsString(btc);
        assertThat(json).isEqualTo("\"BTC\"");

        Asset deserialized = objectMapper.readValue(json, Asset.class);
        assertThat(deserialized).isEqualTo(btc);
    }

    @Test
    @DisplayName("Asset implements Comparable based on code")
    void shouldImplementComparable() {
        Asset btc = Asset.of("BTC");
        Asset eth = Asset.of("ETH");
        assertThat(btc.compareTo(eth)).isNegative();
        assertThat(eth.compareTo(btc)).isPositive();
        assertThat(btc.compareTo(btc)).isZero();
    }
}
