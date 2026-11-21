package com.cryptoexchange.wallet.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class SupportedAssetTest {

    @ParameterizedTest
    @ValueSource(strings = {"BTC", "ETH", "SOL", "USDT", "btc", "Eth", " usdt "})
    @DisplayName("Should recognize valid supported asset symbols case-insensitively")
    void isSupported_validAssets_returnsTrue(String asset) {
        assertThat(SupportedAsset.isSupported(asset)).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"DOGE", "SHIB", "BNB", "", "   "})
    @DisplayName("Should reject unsupported or blank asset symbols")
    void isSupported_invalidAssets_returnsFalse(String asset) {
        assertThat(SupportedAsset.isSupported(asset)).isFalse();
    }

    @Test
    @DisplayName("Should return false when asset symbol is null")
    void isSupported_nullAsset_returnsFalse() {
        assertThat(SupportedAsset.isSupported(null)).isFalse();
    }

    @Test
    @DisplayName("Should parse valid asset string into SupportedAsset enum")
    void fromString_validAsset_returnsEnumOptional() {
        Optional<SupportedAsset> result = SupportedAsset.fromString("btc");
        assertThat(result).contains(SupportedAsset.BTC);
    }

    @Test
    @DisplayName("Should return empty optional when parsing invalid asset string")
    void fromString_invalidAsset_returnsEmpty() {
        Optional<SupportedAsset> result = SupportedAsset.fromString("UNKNOWN");
        assertThat(result).isEmpty();
    }
}
