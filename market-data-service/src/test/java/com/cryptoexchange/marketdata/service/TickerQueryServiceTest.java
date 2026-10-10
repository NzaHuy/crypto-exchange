package com.cryptoexchange.marketdata.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.cryptoexchange.common.enums.ErrorCode;
import com.cryptoexchange.common.exception.ResourceNotFoundException;
import com.cryptoexchange.common.model.Symbol;
import com.cryptoexchange.marketdata.cache.RedisMarketDataCacheService;
import com.cryptoexchange.marketdata.cache.dto.RedisTickerCacheDto;
import com.cryptoexchange.marketdata.client.binance.config.BinanceProperties;
import com.cryptoexchange.marketdata.dto.response.TickerResponse;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class TickerQueryServiceTest {

    @Mock private RedisMarketDataCacheService redisCacheService;

    @Mock private BinanceProperties binanceProperties;

    private TickerQueryService service;

    @BeforeEach
    void setUp() {
        service = new TickerQueryService(redisCacheService, binanceProperties);
    }

    @Test
    @DisplayName("Should return TickerResponse when symbol is supported and cached")
    void getTicker_supportedSymbolWithCache_returnsTickerResponse() {
        Symbol symbol = Symbol.of("BTC_USDT");
        when(binanceProperties.getSymbols()).thenReturn(List.of("BTC_USDT", "ETH_USDT"));

        RedisTickerCacheDto cachedDto =
                new RedisTickerCacheDto(
                        "BTC_USDT",
                        "65000.50",
                        "1500.00",
                        "2.36",
                        "66000.00",
                        "63200.00",
                        "12345.67890000",
                        "802469135.80",
                        "65000.00",
                        "65000.50",
                        1789722243000L);
        when(redisCacheService.getTicker(symbol)).thenReturn(Optional.of(cachedDto));

        TickerResponse response = service.getTicker(symbol);

        assertThat(response).isNotNull();
        assertThat(response.symbol()).isEqualTo("BTC_USDT");
        assertThat(response.lastPrice()).isEqualByComparingTo("65000.50");
        assertThat(response.bestBid()).isEqualByComparingTo("65000.00");
        assertThat(response.bestAsk()).isEqualByComparingTo("65000.50");
        assertThat(response.timestamp()).isEqualTo(1789722243000L);

        verify(redisCacheService).getTicker(symbol);
    }

    @Test
    @DisplayName(
            "Should throw ResourceNotFoundException with TRADING_PAIR_NOT_FOUND for unsupported symbol")
    void getTicker_unsupportedSymbol_throwsTradingPairNotFound() {
        Symbol symbol = Symbol.of("XYZ_USDT");
        when(binanceProperties.getSymbols()).thenReturn(List.of("BTC_USDT", "ETH_USDT"));

        assertThatThrownBy(() -> service.getTicker(symbol))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessageContaining("Trading pair 'XYZ_USDT' is not supported")
                .satisfies(
                        ex -> {
                            ResourceNotFoundException rne = (ResourceNotFoundException) ex;
                            assertThat(rne.getErrorCode())
                                    .isEqualTo(ErrorCode.TRADING_PAIR_NOT_FOUND);
                        });

        verifyNoInteractions(redisCacheService);
    }

    @Test
    @DisplayName(
            "Should throw ResourceNotFoundException with RESOURCE_NOT_FOUND when ticker is not in cache")
    void getTicker_supportedSymbolCacheMiss_throwsResourceNotFound() {
        Symbol symbol = Symbol.of("BTC_USDT");
        when(binanceProperties.getSymbols()).thenReturn(List.of("BTC_USDT", "ETH_USDT"));
        when(redisCacheService.getTicker(symbol)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.getTicker(symbol))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessageContaining("Market data ticker not yet available for symbol 'BTC_USDT'")
                .satisfies(
                        ex -> {
                            ResourceNotFoundException rne = (ResourceNotFoundException) ex;
                            assertThat(rne.getErrorCode()).isEqualTo(ErrorCode.RESOURCE_NOT_FOUND);
                        });

        verify(redisCacheService).getTicker(symbol);
    }

    @Test
    @DisplayName("Should throw NullPointerException when symbol is null")
    void getTicker_nullSymbol_throwsNullPointerException() {
        assertThatThrownBy(() -> service.getTicker(null))
                .isInstanceOf(NullPointerException.class)
                .hasMessageContaining("symbol must not be null");
    }

    @Test
    @DisplayName("Should propagate exception when Redis cache service throws failure")
    void getTicker_redisFailure_propagatesException() {
        Symbol symbol = Symbol.of("BTC_USDT");
        when(binanceProperties.getSymbols()).thenReturn(List.of("BTC_USDT", "ETH_USDT"));
        when(redisCacheService.getTicker(symbol))
                .thenThrow(new RuntimeException("Redis connection error"));

        assertThatThrownBy(() -> service.getTicker(symbol))
                .isInstanceOf(RuntimeException.class)
                .hasMessage("Redis connection error");
    }

    @Test
    @DisplayName("Should return all cached tickers when symbols are configured")
    void getAllTickers_configuredSymbols_returnsAllCachedTickers() {
        when(binanceProperties.getSymbols()).thenReturn(List.of("BTC_USDT", "ETH_USDT"));

        RedisTickerCacheDto btcDto =
                new RedisTickerCacheDto(
                        "BTC_USDT",
                        "65000.50",
                        "1500.00",
                        "2.36",
                        "66000.00",
                        "63200.00",
                        "12345.67890000",
                        "802469135.80",
                        "65000.00",
                        "65000.50",
                        1789722243000L);
        RedisTickerCacheDto ethDto =
                new RedisTickerCacheDto(
                        "ETH_USDT",
                        "3500.00",
                        "100.00",
                        "2.94",
                        "3600.00",
                        "3400.00",
                        "50000.00000000",
                        "175000000.00",
                        "3499.50",
                        "3500.50",
                        1789722243000L);

        List<Symbol> expectedSymbols = List.of(Symbol.of("BTC_USDT"), Symbol.of("ETH_USDT"));
        when(redisCacheService.getTickers(expectedSymbols)).thenReturn(List.of(btcDto, ethDto));

        List<TickerResponse> responses = service.getAllTickers();

        assertThat(responses).hasSize(2);
        assertThat(responses.get(0).symbol()).isEqualTo("BTC_USDT");
        assertThat(responses.get(0).lastPrice()).isEqualByComparingTo("65000.50");
        assertThat(responses.get(1).symbol()).isEqualTo("ETH_USDT");
        assertThat(responses.get(1).lastPrice()).isEqualByComparingTo("3500.00");
    }

    @Test
    @DisplayName("Should return empty list when no symbols are configured")
    void getAllTickers_emptyConfiguredSymbols_returnsEmptyList() {
        when(binanceProperties.getSymbols()).thenReturn(List.of());

        List<TickerResponse> responses = service.getAllTickers();

        assertThat(responses).isEmpty();
        verifyNoInteractions(redisCacheService);
    }

    @Test
    @DisplayName("Should return only cached tickers when there is a partial cache hit")
    void getAllTickers_partialCacheHit_returnsOnlyCachedTickers() {
        when(binanceProperties.getSymbols()).thenReturn(List.of("BTC_USDT", "ETH_USDT"));

        RedisTickerCacheDto btcDto =
                new RedisTickerCacheDto(
                        "BTC_USDT",
                        "65000.50",
                        "1500.00",
                        "2.36",
                        "66000.00",
                        "63200.00",
                        "12345.67890000",
                        "802469135.80",
                        "65000.00",
                        "65000.50",
                        1789722243000L);

        List<Symbol> expectedSymbols = List.of(Symbol.of("BTC_USDT"), Symbol.of("ETH_USDT"));
        when(redisCacheService.getTickers(expectedSymbols)).thenReturn(List.of(btcDto));

        List<TickerResponse> responses = service.getAllTickers();

        assertThat(responses).hasSize(1);
        assertThat(responses.get(0).symbol()).isEqualTo("BTC_USDT");
    }

    @Test
    @DisplayName("Should propagate exception when Redis multiGet fails during getAllTickers")
    void getAllTickers_redisFailure_propagatesException() {
        when(binanceProperties.getSymbols()).thenReturn(List.of("BTC_USDT"));
        when(redisCacheService.getTickers(List.of(Symbol.of("BTC_USDT"))))
                .thenThrow(new RuntimeException("Redis cluster unavailable"));

        assertThatThrownBy(() -> service.getAllTickers())
                .isInstanceOf(RuntimeException.class)
                .hasMessage("Redis cluster unavailable");
    }

    @Test
    @DisplayName("Should deduplicate symbols and ignore malformed entries in getAllTickers")
    void getAllTickers_duplicateAndMalformedSymbols_deduplicatesAndSkipsMalformed() {
        when(binanceProperties.getSymbols())
                .thenReturn(
                        List.of(
                                "BTC_USDT",
                                "btc_usdt",
                                "BTC-USDT",
                                "INVALID_NO_UNDERSCORE",
                                "   ",
                                ""));

        RedisTickerCacheDto btcDto =
                new RedisTickerCacheDto(
                        "BTC_USDT",
                        "65000.50",
                        "1500.00",
                        "2.36",
                        "66000.00",
                        "63200.00",
                        "12345.67890000",
                        "802469135.80",
                        "65000.00",
                        "65000.50",
                        1789722243000L);

        List<Symbol> expectedSymbols = List.of(Symbol.of("BTC_USDT"));
        when(redisCacheService.getTickers(expectedSymbols)).thenReturn(List.of(btcDto));

        List<TickerResponse> responses = service.getAllTickers();

        assertThat(responses).hasSize(1);
        assertThat(responses.get(0).symbol()).isEqualTo("BTC_USDT");
        verify(redisCacheService).getTickers(expectedSymbols);
    }

    @Test
    @DisplayName("Should support symbol when configured with hyphen or lowercase")
    void getTicker_hyphenOrLowercaseInConfig_recognizesAsSupported() {
        Symbol symbol = Symbol.of("BTC_USDT");
        when(binanceProperties.getSymbols()).thenReturn(List.of("btc-usdt"));

        RedisTickerCacheDto btcDto =
                new RedisTickerCacheDto(
                        "BTC_USDT",
                        "65000.50",
                        "1500.00",
                        "2.36",
                        "66000.00",
                        "63200.00",
                        "12345.67890000",
                        "802469135.80",
                        "65000.00",
                        "65000.50",
                        1789722243000L);
        when(redisCacheService.getTicker(symbol)).thenReturn(Optional.of(btcDto));

        TickerResponse response = service.getTicker(symbol);

        assertThat(response).isNotNull();
        assertThat(response.symbol()).isEqualTo("BTC_USDT");
    }

    @Test
    @DisplayName(
            "Should gracefully drop corrupted ticker snapshot and return healthy tickers in getAllTickers")
    void getAllTickers_corruptedSnapshot_dropsCorruptedAndReturnsHealthy() {
        when(binanceProperties.getSymbols()).thenReturn(List.of("BTC_USDT", "ETH_USDT"));

        RedisTickerCacheDto btcDto =
                new RedisTickerCacheDto(
                        "BTC_USDT",
                        "65000.50",
                        "1500.00",
                        "2.36",
                        "66000.00",
                        "63200.00",
                        "12345.67890000",
                        "802469135.80",
                        "65000.00",
                        "65000.50",
                        1789722243000L);
        RedisTickerCacheDto corruptedEthDto =
                new RedisTickerCacheDto(
                        "ETH_USDT",
                        "invalid_numeric_price",
                        "100.00",
                        "2.94",
                        "3600.00",
                        "3400.00",
                        "50000.00000000",
                        "175000000.00",
                        "3499.50",
                        "3500.50",
                        1789722243000L);

        List<Symbol> expectedSymbols = List.of(Symbol.of("BTC_USDT"), Symbol.of("ETH_USDT"));
        when(redisCacheService.getTickers(expectedSymbols))
                .thenReturn(List.of(btcDto, corruptedEthDto));

        List<TickerResponse> responses = service.getAllTickers();

        assertThat(responses).hasSize(1);
        assertThat(responses.get(0).symbol()).isEqualTo("BTC_USDT");
        assertThat(responses.get(0).lastPrice()).isEqualByComparingTo("65000.50");
    }

    @Test
    @DisplayName(
            "Should throw ResourceNotFoundException when cached ticker payload is corrupted in getTicker")
    void getTicker_corruptedSnapshot_throwsResourceNotFoundException() {
        Symbol symbol = Symbol.of("BTC_USDT");
        when(binanceProperties.getSymbols()).thenReturn(List.of("BTC_USDT"));

        RedisTickerCacheDto corruptedDto =
                new RedisTickerCacheDto(
                        "BTC_USDT",
                        "corrupted_number",
                        "1500.00",
                        "2.36",
                        "66000.00",
                        "63200.00",
                        "12345.67890000",
                        "802469135.80",
                        "65000.00",
                        "65000.50",
                        1789722243000L);
        when(redisCacheService.getTicker(symbol)).thenReturn(Optional.of(corruptedDto));

        assertThatThrownBy(() -> service.getTicker(symbol))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessageContaining("Market data ticker data corrupted for symbol 'BTC_USDT'");
    }
}
