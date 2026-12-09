package com.cryptoexchange.marketdata.controller;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.cryptoexchange.common.enums.CandleInterval;
import com.cryptoexchange.common.enums.ErrorCode;
import com.cryptoexchange.common.exception.ResourceNotFoundException;
import com.cryptoexchange.common.model.Symbol;
import com.cryptoexchange.marketdata.dto.response.KlineResponse;
import com.cryptoexchange.marketdata.exception.MarketDataExceptionHandler;
import com.cryptoexchange.marketdata.service.KlineQueryService;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

@WebMvcTest(controllers = KlineController.class)
@Import(MarketDataExceptionHandler.class)
class KlineControllerTest {

    @Autowired private MockMvc mockMvc;

    @MockBean private KlineQueryService klineQueryService;

    @Test
    @DisplayName("Constructor should reject null KlineQueryService")
    void constructor_nullChecks() {
        assertThatThrownBy(() -> new KlineController(null))
                .isInstanceOf(NullPointerException.class)
                .hasMessageContaining("klineQueryService must not be null");
    }

    @Test
    @DisplayName(
            "GET /klines/{symbol}?interval=1m returns 200 OK with 12-element Binance array inside ApiResponse")
    void getKlines_defaultParams_returns200WithBinanceArrayFormat() throws Exception {
        Symbol symbol = Symbol.of("BTC_USDT");
        Instant openTime = Instant.parse("2026-11-01T00:00:00Z");
        KlineResponse bar =
                KlineResponse.of(
                        CandleInterval.ONE_MINUTE,
                        openTime,
                        new BigDecimal("65000.00000000"),
                        new BigDecimal("65500.00000000"),
                        new BigDecimal("64800.00000000"),
                        new BigDecimal("65300.00000000"),
                        new BigDecimal("12.34567890"),
                        new BigDecimal("805432.10000000"),
                        42L);

        when(klineQueryService.getKlines(
                        eq(symbol), eq(CandleInterval.ONE_MINUTE), isNull(), isNull(), eq(500)))
                .thenReturn(List.of(bar));

        mockMvc.perform(get("/klines/BTC_USDT?interval=1m").accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data").isArray())
                .andExpect(jsonPath("$.data.length()").value(1))
                .andExpect(jsonPath("$.data[0]").isArray())
                .andExpect(jsonPath("$.data[0].length()").value(12))
                .andExpect(jsonPath("$.data[0][0]").value(openTime.toEpochMilli()))
                .andExpect(jsonPath("$.data[0][1]").value("65000.00000000"))
                .andExpect(jsonPath("$.data[0][2]").value("65500.00000000"))
                .andExpect(jsonPath("$.data[0][3]").value("64800.00000000"))
                .andExpect(jsonPath("$.data[0][4]").value("65300.00000000"))
                .andExpect(jsonPath("$.data[0][5]").value("12.34567890"))
                .andExpect(jsonPath("$.data[0][6]").value(openTime.toEpochMilli() + 59_999L))
                .andExpect(jsonPath("$.data[0][7]").value("805432.10000000"))
                .andExpect(jsonPath("$.data[0][8]").value(42))
                .andExpect(jsonPath("$.data[0][9]").value("0"))
                .andExpect(jsonPath("$.data[0][10]").value("0"))
                .andExpect(jsonPath("$.data[0][11]").value("0"))
                .andExpect(jsonPath("$.pagination").doesNotExist());

        verify(klineQueryService)
                .getKlines(eq(symbol), eq(CandleInterval.ONE_MINUTE), isNull(), isNull(), eq(500));
    }

    @Test
    @DisplayName("GET /klines/{symbol} passes explicit interval, startTime, endTime, and limit")
    void getKlines_explicitParams_passesAllParamsToService() throws Exception {
        Symbol symbol = Symbol.of("ETH_USDT");
        long start = 1_762_000_000_000L;
        long end = 1_762_010_000_000L;

        when(klineQueryService.getKlines(
                        eq(symbol), eq(CandleInterval.ONE_HOUR), eq(start), eq(end), eq(100)))
                .thenReturn(List.of());

        mockMvc.perform(
                        get("/klines/ETH_USDT")
                                .param("interval", "1h")
                                .param("startTime", String.valueOf(start))
                                .param("endTime", String.valueOf(end))
                                .param("limit", "100")
                                .accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data").isArray())
                .andExpect(jsonPath("$.data").isEmpty());

        verify(klineQueryService)
                .getKlines(eq(symbol), eq(CandleInterval.ONE_HOUR), eq(start), eq(end), eq(100));
    }

    @Test
    @DisplayName("GET /klines/{symbol} normalizes lowercase and hyphenated symbols")
    void getKlines_lowercaseAndHyphen_normalizesAndCallsService() throws Exception {
        Symbol symbol = Symbol.of("BTC_USDT");
        when(klineQueryService.getKlines(
                        eq(symbol), eq(CandleInterval.FIVE_MINUTES), isNull(), isNull(), eq(500)))
                .thenReturn(List.of());

        mockMvc.perform(get("/klines/btc-usdt?interval=5m").accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk());
        mockMvc.perform(get("/klines/btc_usdt?interval=5m").accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk());

        verify(klineQueryService, times(2))
                .getKlines(
                        eq(symbol), eq(CandleInterval.FIVE_MINUTES), isNull(), isNull(), eq(500));
    }

    @Test
    @DisplayName("GET /klines/{symbol} returns 400 INVALID_INPUT when interval is missing")
    void getKlines_missingInterval_returns400() throws Exception {
        mockMvc.perform(get("/klines/BTC_USDT").accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.code").value("INVALID_INPUT"))
                .andExpect(
                        jsonPath("$.message")
                                .value("Required query parameter 'interval' is missing"));

        verifyNoInteractions(klineQueryService);
    }

    @Test
    @DisplayName("GET /klines/{symbol} returns 400 INVALID_INPUT when interval is unsupported")
    void getKlines_unknownInterval_returns400() throws Exception {
        mockMvc.perform(get("/klines/BTC_USDT?interval=2m").accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.code").value("INVALID_INPUT"))
                .andExpect(jsonPath("$.message").value("Unknown candle interval: 2m"));

        verifyNoInteractions(klineQueryService);
    }

    @Test
    @DisplayName(
            "GET /klines/{symbol} returns 400 INVALID_INPUT when numeric query param has wrong type")
    void getKlines_nonNumericQueryParam_returns400() throws Exception {
        mockMvc.perform(
                        get("/klines/BTC_USDT?interval=1m&limit=abc")
                                .accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.code").value("INVALID_INPUT"))
                .andExpect(
                        jsonPath("$.message")
                                .value("Invalid value 'abc' for query parameter 'limit'"));

        mockMvc.perform(
                        get("/klines/BTC_USDT?interval=1m&startTime=notanumber")
                                .accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.code").value("INVALID_INPUT"))
                .andExpect(
                        jsonPath("$.message")
                                .value(
                                        "Invalid value 'notanumber' for query parameter 'startTime'"));

        verifyNoInteractions(klineQueryService);
    }

    @Test
    @DisplayName("GET /klines/{symbol} returns 400 INVALID_INPUT when symbol format is invalid")
    void getKlines_invalidSymbolFormat_returns400() throws Exception {
        mockMvc.perform(
                        get("/klines/INVALID_FORMAT_HERE?interval=1m")
                                .accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.code").value("INVALID_INPUT"));

        verifyNoInteractions(klineQueryService);
    }

    @Test
    @DisplayName("GET /klines/{symbol} returns 404 when symbol is unsupported")
    void getKlines_unsupportedSymbol_returns404() throws Exception {
        Symbol symbol = Symbol.of("SOL_USDT");
        when(klineQueryService.getKlines(
                        eq(symbol), eq(CandleInterval.ONE_MINUTE), isNull(), isNull(), eq(500)))
                .thenThrow(
                        new ResourceNotFoundException(
                                ErrorCode.TRADING_PAIR_NOT_FOUND,
                                "Trading pair 'SOL_USDT' is not supported"));

        mockMvc.perform(get("/klines/SOL_USDT?interval=1m").accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.status").value(404))
                .andExpect(jsonPath("$.code").value("TRADING_PAIR_NOT_FOUND"))
                .andExpect(jsonPath("$.message").value("Trading pair 'SOL_USDT' is not supported"));
    }

    @Test
    @DisplayName("GET /klines/{symbol} returns 400 when service rejects limit or time bounds")
    void getKlines_serviceValidationFailure_returns400() throws Exception {
        Symbol symbol = Symbol.of("BTC_USDT");
        when(klineQueryService.getKlines(
                        eq(symbol), eq(CandleInterval.ONE_MINUTE), isNull(), isNull(), eq(1001)))
                .thenThrow(
                        new IllegalArgumentException(
                                "Query parameter 'limit' must be between 1 and 1000 (received 1001)"));

        mockMvc.perform(
                        get("/klines/BTC_USDT?interval=1m&limit=1001")
                                .accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.code").value("INVALID_INPUT"))
                .andExpect(
                        jsonPath("$.message")
                                .value(
                                        "Query parameter 'limit' must be between 1 and 1000 (received 1001)"));
    }
}
