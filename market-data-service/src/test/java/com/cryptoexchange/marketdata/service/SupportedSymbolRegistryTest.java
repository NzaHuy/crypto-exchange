package com.cryptoexchange.marketdata.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

import com.cryptoexchange.common.enums.ErrorCode;
import com.cryptoexchange.common.exception.ResourceNotFoundException;
import com.cryptoexchange.common.model.Symbol;
import com.cryptoexchange.marketdata.client.binance.config.BinanceProperties;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class SupportedSymbolRegistryTest {

    @Mock private BinanceProperties binanceProperties;

    @Test
    @DisplayName("Constructor throws NullPointerException when BinanceProperties is null")
    void constructor_nullProperties_throwsNullPointerException() {
        assertThatThrownBy(() -> new SupportedSymbolRegistry(null))
                .isInstanceOf(NullPointerException.class)
                .hasMessageContaining("binanceProperties must not be null");
    }

    @Test
    @DisplayName("Handles null or empty symbols list gracefully")
    void constructor_nullOrEmptySymbols_initializesEmptyRegistry() {
        when(binanceProperties.getSymbols()).thenReturn(null);
        SupportedSymbolRegistry registryNull = new SupportedSymbolRegistry(binanceProperties);
        assertThat(registryNull.getSupportedSymbols()).isEmpty();
        assertThat(registryNull.getSupportedSymbolSet()).isEmpty();
        assertThat(registryNull.isSupported(Symbol.of("BTC_USDT"))).isFalse();

        when(binanceProperties.getSymbols()).thenReturn(Collections.emptyList());
        SupportedSymbolRegistry registryEmpty = new SupportedSymbolRegistry(binanceProperties);
        assertThat(registryEmpty.getSupportedSymbols()).isEmpty();
        assertThat(registryEmpty.getSupportedSymbolSet()).isEmpty();
    }

    @Test
    @DisplayName("Parses valid symbols, normalizes casing/hyphens, and ignores duplicates")
    void constructor_validSymbols_populatesRegistry() {
        when(binanceProperties.getSymbols())
                .thenReturn(List.of("BTC_USDT", "ETH_USDT", "btc_usdt", "BTC-USDT", "SOL_USDT"));

        SupportedSymbolRegistry registry = new SupportedSymbolRegistry(binanceProperties);

        assertThat(registry.getSupportedSymbols())
                .containsExactly(
                        Symbol.of("BTC_USDT"), Symbol.of("ETH_USDT"), Symbol.of("SOL_USDT"));
        assertThat(registry.getSupportedSymbolSet())
                .containsExactlyInAnyOrder(
                        Symbol.of("BTC_USDT"), Symbol.of("ETH_USDT"), Symbol.of("SOL_USDT"));
        assertThat(registry.isSupported(Symbol.of("BTC_USDT"))).isTrue();
        assertThat(registry.isSupported(Symbol.of("ETH_USDT"))).isTrue();
        assertThat(registry.isSupported(Symbol.of("ADA_USDT"))).isFalse();
        assertThat(registry.isSupported(null)).isFalse();
    }

    @Test
    @DisplayName("Ignores null, blank, and malformed symbols during parsing")
    void constructor_malformedSymbols_filteredOutWithWarning() {
        when(binanceProperties.getSymbols())
                .thenReturn(
                        Arrays.asList(
                                null,
                                "",
                                "   ",
                                "INVALIDFORMAT",
                                "BTC_USDT",
                                "SAME_SAME")); // identical base/quote

        SupportedSymbolRegistry registry = new SupportedSymbolRegistry(binanceProperties);

        assertThat(registry.getSupportedSymbols()).containsExactly(Symbol.of("BTC_USDT"));
    }

    @Test
    @DisplayName("validateSupported succeeds for supported symbol and throws for unsupported")
    void validateSupported_behavior() {
        when(binanceProperties.getSymbols()).thenReturn(List.of("BTC_USDT"));
        SupportedSymbolRegistry registry = new SupportedSymbolRegistry(binanceProperties);

        // Success
        registry.validateSupported(Symbol.of("BTC_USDT"));

        // Throws NullPointerException when symbol is null
        assertThatThrownBy(() -> registry.validateSupported(null))
                .isInstanceOf(NullPointerException.class)
                .hasMessageContaining("symbol must not be null");

        // Throws ResourceNotFoundException with TRADING_PAIR_NOT_FOUND when unsupported
        assertThatThrownBy(() -> registry.validateSupported(Symbol.of("ETH_USDT")))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessageContaining("Trading pair 'ETH_USDT' is not supported")
                .satisfies(
                        ex -> {
                            ResourceNotFoundException rne = (ResourceNotFoundException) ex;
                            assertThat(rne.getErrorCode())
                                    .isEqualTo(ErrorCode.TRADING_PAIR_NOT_FOUND);
                        });
    }

    @Test
    @DisplayName("Returns unmodifiable collections")
    void collections_areUnmodifiable() {
        when(binanceProperties.getSymbols()).thenReturn(List.of("BTC_USDT"));
        SupportedSymbolRegistry registry = new SupportedSymbolRegistry(binanceProperties);

        assertThatThrownBy(() -> registry.getSupportedSymbols().add(Symbol.of("ETH_USDT")))
                .isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> registry.getSupportedSymbolSet().add(Symbol.of("ETH_USDT")))
                .isInstanceOf(UnsupportedOperationException.class);
    }
}
