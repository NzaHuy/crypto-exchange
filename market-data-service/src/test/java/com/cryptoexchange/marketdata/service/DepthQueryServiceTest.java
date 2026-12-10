package com.cryptoexchange.marketdata.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.cryptoexchange.common.enums.ErrorCode;
import com.cryptoexchange.common.exception.ResourceNotFoundException;
import com.cryptoexchange.common.model.Symbol;
import com.cryptoexchange.marketdata.cache.RedisMarketDataCacheService;
import com.cryptoexchange.marketdata.cache.dto.RedisOrderBookCacheDto;
import com.cryptoexchange.marketdata.dto.response.DepthResponse;
import com.cryptoexchange.marketdata.exception.ServiceUnavailableException;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class DepthQueryServiceTest {

    @Mock private RedisMarketDataCacheService redisCacheService;

    @Mock private SupportedSymbolRegistry supportedSymbolRegistry;

    private DepthQueryService service;

    @BeforeEach
    void setUp() {
        service = new DepthQueryService(redisCacheService, supportedSymbolRegistry);
    }

    @Test
    @DisplayName("Constructor should reject null arguments")
    void constructor_nullChecks() {
        assertThatThrownBy(() -> new DepthQueryService(null, supportedSymbolRegistry))
                .isInstanceOf(NullPointerException.class)
                .hasMessageContaining("redisCacheService must not be null");

        assertThatThrownBy(() -> new DepthQueryService(redisCacheService, null))
                .isInstanceOf(NullPointerException.class)
                .hasMessageContaining("supportedSymbolRegistry must not be null");
    }

    @Test
    @DisplayName("Should return full snapshot when cached depth fits within limit")
    void getDepth_validSnapshotWithinLimit_returnsDepthResponse() {
        Symbol symbol = Symbol.of("BTC_USDT");
        RedisOrderBookCacheDto cached =
                new RedisOrderBookCacheDto(
                        "BTC_USDT",
                        123456L,
                        List.of(List.of("65000.00", "1.50000"), List.of("64999.50", "2.00000")),
                        List.of(List.of("65000.50", "0.75000"), List.of("65001.00", "3.25000")),
                        1789722243000L);
        when(redisCacheService.getDepth(symbol)).thenReturn(Optional.of(cached));

        DepthResponse response = service.getDepth(symbol, 20);

        assertThat(response.lastUpdateId()).isEqualTo(123456L);
        assertThat(response.bids())
                .containsExactly(List.of("65000.00", "1.50000"), List.of("64999.50", "2.00000"));
        assertThat(response.asks())
                .containsExactly(List.of("65000.50", "0.75000"), List.of("65001.00", "3.25000"));
        verify(supportedSymbolRegistry).validateSupported(symbol);
        verify(redisCacheService).getDepth(symbol);
    }

    @Test
    @DisplayName("Should slice bids and asks to requested limit preserving order and string format")
    void getDepth_limitSmallerThanCachedLevels_slicesBidsAndAsks() {
        Symbol symbol = Symbol.of("BTC_USDT");
        RedisOrderBookCacheDto cached =
                new RedisOrderBookCacheDto(
                        "BTC_USDT",
                        999L,
                        List.of(
                                List.of("65000.00", "1.00"),
                                List.of("64999.00", "2.00"),
                                List.of("64998.00", "3.00")),
                        List.of(
                                List.of("65001.00", "0.50"),
                                List.of("65002.00", "1.50"),
                                List.of("65003.00", "2.50")),
                        1789722243000L);
        when(redisCacheService.getDepth(symbol)).thenReturn(Optional.of(cached));

        DepthResponse response = service.getDepth(symbol, 2);

        assertThat(response.lastUpdateId()).isEqualTo(999L);
        assertThat(response.bids())
                .containsExactly(List.of("65000.00", "1.00"), List.of("64999.00", "2.00"));
        assertThat(response.asks())
                .containsExactly(List.of("65001.00", "0.50"), List.of("65002.00", "1.50"));
    }

    @Test
    @DisplayName("Should return empty bids and asks when cached order book sides are empty")
    void getDepth_emptyBookSides_returnsEmptyLists() {
        Symbol symbol = Symbol.of("ETH_USDT");
        RedisOrderBookCacheDto cached =
                new RedisOrderBookCacheDto("ETH_USDT", 42L, List.of(), List.of(), 1789722243000L);
        when(redisCacheService.getDepth(symbol)).thenReturn(Optional.of(cached));

        DepthResponse response = service.getDepth(symbol, 5);

        assertThat(response.lastUpdateId()).isEqualTo(42L);
        assertThat(response.bids()).isEmpty();
        assertThat(response.asks()).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(ints = {-10, -1, 0, 21, 50, 100})
    @DisplayName("Should reject limit outside allowed bounds [1, 20]")
    void getDepth_invalidLimit_throwsIllegalArgumentException(int invalidLimit) {
        Symbol symbol = Symbol.of("BTC_USDT");

        assertThatThrownBy(() -> service.getDepth(symbol, invalidLimit))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("limit")
                .hasMessageContaining("1")
                .hasMessageContaining("20");

        verify(supportedSymbolRegistry).validateSupported(symbol);
        verifyNoInteractions(redisCacheService);
    }

    @Test
    @DisplayName("Should throw ResourceNotFoundException when symbol is unsupported")
    void getDepth_unsupportedSymbol_throwsResourceNotFoundException() {
        Symbol symbol = Symbol.of("XYZ_USDT");
        doThrow(
                        new ResourceNotFoundException(
                                ErrorCode.TRADING_PAIR_NOT_FOUND,
                                "Trading pair 'XYZ_USDT' is not supported"))
                .when(supportedSymbolRegistry)
                .validateSupported(symbol);

        assertThatThrownBy(() -> service.getDepth(symbol, 20))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessageContaining("Trading pair 'XYZ_USDT' is not supported")
                .satisfies(
                        ex ->
                                assertThat(((ResourceNotFoundException) ex).getErrorCode())
                                        .isEqualTo(ErrorCode.TRADING_PAIR_NOT_FOUND));

        verifyNoInteractions(redisCacheService);
    }

    @Test
    @DisplayName("Should throw ServiceUnavailableException when depth snapshot is missing in Redis")
    void getDepth_cacheMiss_throwsServiceUnavailableException() {
        Symbol symbol = Symbol.of("BTC_USDT");
        when(redisCacheService.getDepth(symbol)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.getDepth(symbol, 20))
                .isInstanceOf(ServiceUnavailableException.class)
                .hasMessageContaining("BTC_USDT")
                .satisfies(
                        ex ->
                                assertThat(((ServiceUnavailableException) ex).getErrorCode())
                                        .isEqualTo(ErrorCode.SERVICE_UNAVAILABLE));
    }

    @Test
    @DisplayName("Should throw NullPointerException when symbol is null")
    void getDepth_nullSymbol_throwsNullPointerException() {
        assertThatThrownBy(() -> service.getDepth(null, 20))
                .isInstanceOf(NullPointerException.class)
                .hasMessageContaining("symbol must not be null");
    }
}
