package com.cryptoexchange.trading.util;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.cryptoexchange.common.enums.ErrorCode;
import com.cryptoexchange.common.exception.ResourceNotFoundException;
import java.util.Locale;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

class SymbolNormalizerTest {

    @Test
    @DisplayName("normalize preserves canonical symbol")
    void shouldPreserveCanonicalSymbol() {
        assertThat(SymbolNormalizer.normalize("BTC_USDT")).isEqualTo("BTC_USDT");
        assertThat(SymbolNormalizer.normalize("ETH_USDT")).isEqualTo("ETH_USDT");
        assertThat(SymbolNormalizer.normalize("SOL_USDT")).isEqualTo("SOL_USDT");
    }

    @Test
    @DisplayName("normalize converts lowercase to uppercase")
    void shouldConvertLowerCaseToUpperCase() {
        assertThat(SymbolNormalizer.normalize("btc_usdt")).isEqualTo("BTC_USDT");
        assertThat(SymbolNormalizer.normalize("eth_usdt")).isEqualTo("ETH_USDT");
    }

    @Test
    @DisplayName("normalize replaces hyphen delimiter with underscore")
    void shouldReplaceHyphenWithUnderscore() {
        assertThat(SymbolNormalizer.normalize("BTC-USDT")).isEqualTo("BTC_USDT");
        assertThat(SymbolNormalizer.normalize("btc-usdt")).isEqualTo("BTC_USDT");
        assertThat(SymbolNormalizer.normalize("eth-usdt")).isEqualTo("ETH_USDT");
    }

    @Test
    @DisplayName("normalize trims leading and trailing whitespace")
    void shouldTrimLeadingAndTrailingWhitespace() {
        assertThat(SymbolNormalizer.normalize("  BTC_USDT  ")).isEqualTo("BTC_USDT");
        assertThat(SymbolNormalizer.normalize("\tbtc-usdt\n")).isEqualTo("BTC_USDT");
    }

    @Test
    @DisplayName("normalize handles Turkish locale safely without dotted I")
    void shouldHandleTurkishLocaleSafely() {
        Locale defaultLocale = Locale.getDefault();
        try {
            Locale.setDefault(Locale.forLanguageTag("tr-TR"));
            assertThat(SymbolNormalizer.normalize("bit_usdt")).isEqualTo("BIT_USDT");
        } finally {
            Locale.setDefault(defaultLocale);
        }
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"   ", "\t\n"})
    @DisplayName("normalize throws ResourceNotFoundException on null or blank symbol")
    void shouldThrowNotFoundOnNullOrBlankSymbol(String invalidSymbol) {
        assertThatThrownBy(() -> SymbolNormalizer.normalize(invalidSymbol))
                .isInstanceOf(ResourceNotFoundException.class)
                .satisfies(
                        ex -> {
                            ResourceNotFoundException rnf = (ResourceNotFoundException) ex;
                            assertThat(rnf.getErrorCode())
                                    .isEqualTo(ErrorCode.TRADING_PAIR_NOT_FOUND);
                            assertThat(rnf.getMessage()).doesNotContain("   ");
                        });
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "AB", // Too short (no delimiter)
                "BTCUSDT", // Missing delimiter
                "BTC__USDT", // Double underscore delimiter
                "___", // Only underscores
                "_USDT", // Missing base asset
                "BTC_", // Missing quote asset
                "TOOLONGSYMBOLNAMETHATEXCEEDSTWENTYCHARACTERS_USDT", // Too long (> 20)
                "BTC/USDT", // Path slash
                "BTC@USDT", // Special char @
                "BTC$USDT", // Special char $
                "BTC USDT", // Whitespace in between
                "BTC.USDT", // Dot
                "../../ETC" // Path traversal attempt
            })
    @DisplayName("normalize throws ResourceNotFoundException on malformed or unsupported symbol")
    void shouldThrowNotFoundOnMalformedSymbol(String malformedSymbol) {
        assertThatThrownBy(() -> SymbolNormalizer.normalize(malformedSymbol))
                .isInstanceOf(ResourceNotFoundException.class)
                .satisfies(
                        ex -> {
                            ResourceNotFoundException rnf = (ResourceNotFoundException) ex;
                            assertThat(rnf.getErrorCode())
                                    .isEqualTo(ErrorCode.TRADING_PAIR_NOT_FOUND);
                            assertThat(rnf.getMessage())
                                    .isEqualTo("Trading pair not found: " + malformedSymbol.trim());
                        });
    }
}
