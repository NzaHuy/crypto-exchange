package com.cryptoexchange.marketdata.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.cryptoexchange.common.enums.CandleInterval;
import com.cryptoexchange.common.enums.ErrorCode;
import com.cryptoexchange.common.exception.ResourceNotFoundException;
import com.cryptoexchange.common.model.Symbol;
import com.cryptoexchange.marketdata.dto.response.KlineResponse;
import com.cryptoexchange.marketdata.repository.KlineRepository;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class KlineQueryServiceTest {

    @Mock private KlineRepository klineRepository;
    @Mock private SupportedSymbolRegistry supportedSymbolRegistry;

    private KlineQueryService service;

    @BeforeEach
    void setUp() {
        service = new KlineQueryService(klineRepository, supportedSymbolRegistry);
    }

    @Test
    @DisplayName("Constructor should reject null dependencies")
    void constructor_nullChecks() {
        assertThatThrownBy(() -> new KlineQueryService(null, supportedSymbolRegistry))
                .isInstanceOf(NullPointerException.class)
                .hasMessageContaining("klineRepository must not be null");
        assertThatThrownBy(() -> new KlineQueryService(klineRepository, null))
                .isInstanceOf(NullPointerException.class)
                .hasMessageContaining("supportedSymbolRegistry must not be null");
    }

    @Test
    @DisplayName("getKlines should validate supported symbol and delegate to KlineRepository")
    void getKlines_validInputs_delegatesToRepository() {
        Symbol symbol = Symbol.of("BTC_USDT");
        long startMs = 1_762_000_000_000L;
        long endMs = 1_762_003_600_000L;
        KlineResponse kline =
                KlineResponse.of(
                        CandleInterval.ONE_HOUR,
                        Instant.ofEpochMilli(startMs),
                        new BigDecimal("65000.00000000"),
                        new BigDecimal("65500.00000000"),
                        new BigDecimal("64800.00000000"),
                        new BigDecimal("65200.00000000"),
                        new BigDecimal("10.00000000"),
                        new BigDecimal("652000.00000000"),
                        25L);

        when(klineRepository.findKlines(
                        symbol,
                        CandleInterval.ONE_HOUR,
                        Instant.ofEpochMilli(startMs),
                        Instant.ofEpochMilli(endMs),
                        100))
                .thenReturn(List.of(kline));

        List<KlineResponse> result =
                service.getKlines(symbol, CandleInterval.ONE_HOUR, startMs, endMs, 100);

        assertThat(result).containsExactly(kline);
        verify(supportedSymbolRegistry).validateSupported(symbol);
        verify(klineRepository)
                .findKlines(
                        symbol,
                        CandleInterval.ONE_HOUR,
                        Instant.ofEpochMilli(startMs),
                        Instant.ofEpochMilli(endMs),
                        100);
    }

    @Test
    @DisplayName("getKlines should allow null startTime and endTime and boundary limit=1000")
    void getKlines_nullTimeBoundsAndMaxLimit_delegatesWithNullInstants() {
        Symbol symbol = Symbol.of("ETH_USDT");
        when(klineRepository.findKlines(symbol, CandleInterval.ONE_MINUTE, null, null, 1000))
                .thenReturn(List.of());

        List<KlineResponse> result =
                service.getKlines(symbol, CandleInterval.ONE_MINUTE, null, null, 1000);

        assertThat(result).isEmpty();
        verify(supportedSymbolRegistry).validateSupported(symbol);
        verify(klineRepository).findKlines(symbol, CandleInterval.ONE_MINUTE, null, null, 1000);
    }

    @Test
    @DisplayName("getKlines should allow startTime equal to endTime")
    void getKlines_equalStartAndEndTime_isValid() {
        Symbol symbol = Symbol.of("BTC_USDT");
        long ts = 1_762_000_000_000L;
        Instant instant = Instant.ofEpochMilli(ts);
        when(klineRepository.findKlines(symbol, CandleInterval.ONE_DAY, instant, instant, 500))
                .thenReturn(List.of());

        List<KlineResponse> result = service.getKlines(symbol, CandleInterval.ONE_DAY, ts, ts, 500);

        assertThat(result).isEmpty();
        verify(klineRepository).findKlines(symbol, CandleInterval.ONE_DAY, instant, instant, 500);
    }

    @Test
    @DisplayName("getKlines should throw NullPointerException when symbol or interval is null")
    void getKlines_nullSymbolOrInterval_throwsNullPointerException() {
        assertThatThrownBy(
                        () -> service.getKlines(null, CandleInterval.ONE_MINUTE, null, null, 500))
                .isInstanceOf(NullPointerException.class)
                .hasMessageContaining("symbol must not be null");
        assertThatThrownBy(() -> service.getKlines(Symbol.of("BTC_USDT"), null, null, null, 500))
                .isInstanceOf(NullPointerException.class)
                .hasMessageContaining("interval must not be null");

        verifyNoInteractions(klineRepository);
    }

    @Test
    @DisplayName("getKlines should throw ResourceNotFoundException when symbol is unsupported")
    void getKlines_unsupportedSymbol_throwsResourceNotFound() {
        Symbol symbol = Symbol.of("SOL_USDT");
        doThrow(
                        new ResourceNotFoundException(
                                ErrorCode.TRADING_PAIR_NOT_FOUND,
                                "Trading pair 'SOL_USDT' is not supported"))
                .when(supportedSymbolRegistry)
                .validateSupported(symbol);

        assertThatThrownBy(
                        () -> service.getKlines(symbol, CandleInterval.ONE_MINUTE, null, null, 500))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessageContaining("Trading pair 'SOL_USDT' is not supported");

        verifyNoInteractions(klineRepository);
    }

    @ParameterizedTest
    @ValueSource(ints = {0, -1, -50, 1001, 5000})
    @DisplayName("getKlines should reject limit outside [1, 1000]")
    void getKlines_invalidLimit_throwsIllegalArgumentException(int invalidLimit) {
        Symbol symbol = Symbol.of("BTC_USDT");

        assertThatThrownBy(
                        () ->
                                service.getKlines(
                                        symbol,
                                        CandleInterval.ONE_MINUTE,
                                        null,
                                        null,
                                        invalidLimit))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Query parameter 'limit' must be between 1 and 1000");

        verify(supportedSymbolRegistry).validateSupported(symbol);
        verifyNoInteractions(klineRepository);
    }

    @Test
    @DisplayName(
            "getKlines should reject negative startTime, negative endTime, or startTime > endTime")
    void getKlines_invalidTimeBounds_throwsIllegalArgumentException() {
        Symbol symbol = Symbol.of("BTC_USDT");

        assertThatThrownBy(
                        () -> service.getKlines(symbol, CandleInterval.ONE_MINUTE, -1L, null, 500))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("startTime");

        assertThatThrownBy(
                        () -> service.getKlines(symbol, CandleInterval.ONE_MINUTE, null, -5L, 500))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("endTime");

        assertThatThrownBy(
                        () ->
                                service.getKlines(
                                        symbol, CandleInterval.ONE_MINUTE, 2_000L, 1_000L, 500))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("startTime");

        verifyNoInteractions(klineRepository);
    }
}
