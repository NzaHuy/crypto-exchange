package com.cryptoexchange.marketdata.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.cryptoexchange.common.enums.ErrorCode;
import com.cryptoexchange.common.enums.OrderSide;
import com.cryptoexchange.common.exception.ResourceNotFoundException;
import com.cryptoexchange.common.model.Symbol;
import com.cryptoexchange.marketdata.client.binance.config.BinanceProperties;
import com.cryptoexchange.marketdata.dto.response.TradeResponse;
import com.cryptoexchange.marketdata.repository.TradeRepository;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class TradeQueryServiceTest {

    @Mock private TradeRepository tradeRepository;

    @Mock private BinanceProperties binanceProperties;

    private TradeQueryService service;

    @BeforeEach
    void setUp() {
        lenient()
                .when(binanceProperties.getSymbols())
                .thenReturn(List.of("BTC_USDT", "ETH_USDT", "invalid_symbol", ""));
        service = new TradeQueryService(tradeRepository, binanceProperties);
    }

    @Test
    @DisplayName("Constructor should reject null arguments")
    void constructor_nullChecks() {
        assertThatThrownBy(() -> new TradeQueryService(null, binanceProperties))
                .isInstanceOf(NullPointerException.class)
                .hasMessageContaining("tradeRepository must not be null");

        assertThatThrownBy(() -> new TradeQueryService(tradeRepository, null))
                .isInstanceOf(NullPointerException.class)
                .hasMessageContaining("binanceProperties must not be null");
    }

    @Test
    @DisplayName("Constructor should handle null or empty binance properties symbols list")
    void constructor_emptySymbolsList() {
        when(binanceProperties.getSymbols()).thenReturn(null);
        TradeQueryService emptyService = new TradeQueryService(tradeRepository, binanceProperties);

        assertThatThrownBy(() -> emptyService.getRecentTrades(Symbol.of("BTC_USDT"), 50))
                .isInstanceOf(ResourceNotFoundException.class);

        when(binanceProperties.getSymbols()).thenReturn(Collections.emptyList());
        TradeQueryService emptyListService =
                new TradeQueryService(tradeRepository, binanceProperties);

        assertThatThrownBy(() -> emptyListService.getRecentTrades(Symbol.of("BTC_USDT"), 50))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    @DisplayName("Should query repository and return trade responses for supported symbol")
    void getRecentTrades_supportedSymbol_returnsTrades() {
        Symbol symbol = Symbol.of("BTC_USDT");
        int limit = 20;

        TradeResponse trade =
                TradeResponse.of(
                        UUID.randomUUID(),
                        1001L,
                        "BTC_USDT",
                        new BigDecimal("65000.50"),
                        new BigDecimal("0.50000000"),
                        new BigDecimal("32500.25000000"),
                        Instant.now(),
                        OrderSide.BUY);

        when(tradeRepository.findRecentTrades(symbol, limit)).thenReturn(List.of(trade));

        List<TradeResponse> result = service.getRecentTrades(symbol, limit);

        assertThat(result).hasSize(1);
        assertThat(result.get(0)).isEqualTo(trade);
        assertThat(result.get(0).isBuyerMaker()).isTrue();
        verify(tradeRepository).findRecentTrades(symbol, limit);
    }

    @Test
    @DisplayName(
            "Should throw ResourceNotFoundException with TRADING_PAIR_NOT_FOUND when symbol is unsupported")
    void getRecentTrades_unsupportedSymbol_throwsResourceNotFound() {
        Symbol symbol = Symbol.of("SOL_USDT");

        assertThatThrownBy(() -> service.getRecentTrades(symbol, 50))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessageContaining("Trading pair 'SOL_USDT' is not supported")
                .satisfies(
                        ex -> {
                            ResourceNotFoundException rne = (ResourceNotFoundException) ex;
                            assertThat(rne.getErrorCode())
                                    .isEqualTo(ErrorCode.TRADING_PAIR_NOT_FOUND);
                        });

        verifyNoInteractions(tradeRepository);
    }

    @Test
    @DisplayName("Should throw NullPointerException when symbol is null")
    void getRecentTrades_nullSymbol_throwsNullPointerException() {
        assertThatThrownBy(() -> service.getRecentTrades(null, 50))
                .isInstanceOf(NullPointerException.class)
                .hasMessageContaining("symbol must not be null");

        verifyNoInteractions(tradeRepository);
    }

    @ParameterizedTest
    @ValueSource(ints = {0, -1, -50, 501, 1000})
    @DisplayName("Should throw IllegalArgumentException when limit is outside [1, 500]")
    void getRecentTrades_invalidLimit_throwsIllegalArgumentException(int invalidLimit) {
        Symbol symbol = Symbol.of("BTC_USDT");

        assertThatThrownBy(() -> service.getRecentTrades(symbol, invalidLimit))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Query parameter 'limit' must be between 1 and 500");

        verifyNoInteractions(tradeRepository);
    }
}
