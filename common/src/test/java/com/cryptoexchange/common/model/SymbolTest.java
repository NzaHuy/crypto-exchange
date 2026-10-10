package com.cryptoexchange.common.model;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class SymbolTest {

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    @DisplayName("Symbol accepts valid BASE_QUOTE format and provides domain helpers")
    void shouldAcceptValidTradingPairSymbols() {
        Symbol symbol = Symbol.of("BTC_USDT");
        assertThat(symbol.value()).isEqualTo("BTC_USDT");
        assertThat(symbol.toString()).isEqualTo("BTC_USDT");
        assertThat(symbol.baseAsset()).isEqualTo("BTC");
        assertThat(symbol.quoteAsset()).isEqualTo("USDT");
        assertThat(symbol.base()).isEqualTo(Asset.of("BTC"));
        assertThat(symbol.quote()).isEqualTo(Asset.of("USDT"));
        assertThat(symbol.displayFormat()).isEqualTo("BTC/USDT");

        Symbol createdFromAssets = Symbol.of(Asset.of("ETH"), Asset.of("BTC"));
        assertThat(createdFromAssets.value()).isEqualTo("ETH_BTC");

        Symbol createdFromStrings = Symbol.of("SOL", "USDC");
        assertThat(createdFromStrings.value()).isEqualTo("SOL_USDC");

        assertThat(Symbol.of(null)).isNull();
    }

    @Test
    @DisplayName("Symbol.parse and tryParse normalize whitespace, casing, and hyphens")
    void shouldParseAndNormalizeTradingPairSymbols() {
        Symbol parsedLowerHyphen = Symbol.parse("btc-usdt");
        assertThat(parsedLowerHyphen.value()).isEqualTo("BTC_USDT");

        Symbol parsedWhitespace = Symbol.parse("  ETH_USDT  ");
        assertThat(parsedWhitespace.value()).isEqualTo("ETH_USDT");

        assertThat(Symbol.tryParse("btc-usdt")).contains(Symbol.of("BTC_USDT"));
        assertThat(Symbol.tryParse("invalid-no-delimiter")).isEmpty();
        assertThat(Symbol.tryParse("BTC_BTC")).isEmpty();
        assertThat(Symbol.tryParse("")).isEmpty();
        assertThat(Symbol.tryParse(null)).isEmpty();
        assertThat(Symbol.tryParse("   ")).isEmpty();

        assertThatThrownBy(() -> Symbol.parse(null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Trading pair symbol must not be blank");

        assertThatThrownBy(() -> Symbol.parse("   "))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Trading pair symbol must not be blank");
    }

    @Test
    @DisplayName("Symbol rejects invalid formats or identical base and quote")
    void shouldRejectInvalidTradingPairSymbols() {
        assertThatThrownBy(() -> new Symbol(null))
                .isInstanceOf(NullPointerException.class)
                .hasMessageContaining("Symbol value must not be null");

        assertThatThrownBy(() -> new Symbol(""))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Invalid trading pair symbol format");

        assertThatThrownBy(() -> new Symbol("BTC"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Invalid trading pair symbol format");

        assertThatThrownBy(() -> new Symbol("btc_usdt"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Invalid trading pair symbol format");

        assertThatThrownBy(() -> new Symbol("BTC/USDT"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Invalid trading pair symbol format");

        assertThatThrownBy(() -> new Symbol("BTC_BTC"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Base asset and quote asset cannot be identical");
    }

    @Test
    @DisplayName("Symbol serializes and deserializes as plain JSON string")
    void shouldSerializeAndDeserializeAsJsonString() throws Exception {
        Symbol symbol = Symbol.of("BTC_USDT");
        String json = objectMapper.writeValueAsString(symbol);
        assertThat(json).isEqualTo("\"BTC_USDT\"");

        Symbol deserialized = objectMapper.readValue(json, Symbol.class);
        assertThat(deserialized).isEqualTo(symbol);
    }

    @Test
    @DisplayName("Symbol implements Comparable based on canonical value")
    void shouldImplementComparable() {
        Symbol btc = Symbol.of("BTC_USDT");
        Symbol eth = Symbol.of("ETH_USDT");
        assertThat(btc.compareTo(eth)).isNegative();
        assertThat(eth.compareTo(btc)).isPositive();
        assertThat(btc.compareTo(btc)).isZero();
    }
}
