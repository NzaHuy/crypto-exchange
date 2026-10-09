package com.cryptoexchange.marketdata.controller;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.cryptoexchange.common.constant.HeaderConstants;
import com.cryptoexchange.common.enums.ErrorCode;
import com.cryptoexchange.common.exception.ResourceNotFoundException;
import com.cryptoexchange.common.model.Symbol;
import com.cryptoexchange.marketdata.dto.response.TickerResponse;
import com.cryptoexchange.marketdata.exception.MarketDataExceptionHandler;
import com.cryptoexchange.marketdata.service.TickerQueryService;
import java.math.BigDecimal;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

@WebMvcTest(controllers = TickerController.class)
@Import(MarketDataExceptionHandler.class)
class TickerControllerTest {

    @Autowired private MockMvc mockMvc;

    @MockBean private TickerQueryService tickerQueryService;

    @Test
    @DisplayName("GET /ticker/{symbol} returns 200 OK wrapped in ApiResponse envelope")
    void getTickerBySymbol_validSymbol_returns200WithApiResponseEnvelope() throws Exception {
        Symbol symbol = Symbol.of("BTC_USDT");
        TickerResponse response = createSampleTickerResponse("BTC_USDT");
        when(tickerQueryService.getTicker(eq(symbol))).thenReturn(response);

        mockMvc.perform(get("/ticker/BTC_USDT").accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.symbol").value("BTC_USDT"))
                .andExpect(jsonPath("$.data.lastPrice").value("65000.50"))
                .andExpect(jsonPath("$.data.priceChange").value("1500.00"))
                .andExpect(jsonPath("$.data.priceChangePercent").value("2.36"))
                .andExpect(jsonPath("$.data.highPrice").value("66000.00"))
                .andExpect(jsonPath("$.data.lowPrice").value("63200.00"))
                .andExpect(jsonPath("$.data.volume").value("12345.67890000"))
                .andExpect(jsonPath("$.data.quoteVolume").value("802469135.80"))
                .andExpect(jsonPath("$.data.bestBid").value("65000.00"))
                .andExpect(jsonPath("$.data.bestAsk").value("65000.50"))
                .andExpect(jsonPath("$.data.timestamp").value(1789722243000L));

        verify(tickerQueryService).getTicker(eq(symbol));
    }

    @Test
    @DisplayName("GET /ticker/{symbol} normalizes lowercase and hyphenated symbol")
    void getTickerBySymbol_lowercaseOrHyphen_normalizesAndReturns200() throws Exception {
        Symbol symbol = Symbol.of("BTC_USDT");
        TickerResponse response = createSampleTickerResponse("BTC_USDT");
        when(tickerQueryService.getTicker(eq(symbol))).thenReturn(response);

        mockMvc.perform(get("/ticker/btc_usdt").accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.symbol").value("BTC_USDT"));

        mockMvc.perform(get("/ticker/BTC-USDT").accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.symbol").value("BTC_USDT"));
    }

    @Test
    @DisplayName("GET /ticker/{symbol} returns 400 Bad Request when symbol format is invalid")
    void getTickerBySymbol_invalidFormat_returns400ApiErrorResponse() throws Exception {
        mockMvc.perform(get("/ticker/INVALID_FORMAT_HERE").accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.code").value("INVALID_INPUT"))
                .andExpect(jsonPath("$.path").value("/ticker/INVALID_FORMAT_HERE"))
                .andExpect(jsonPath("$.traceId").exists());
    }

    @Test
    @DisplayName("GET /ticker/{symbol} returns 404 when symbol is unsupported")
    void getTickerBySymbol_unsupportedSymbol_returns404TradingPairNotFound() throws Exception {
        Symbol symbol = Symbol.of("XYZ_USDT");
        when(tickerQueryService.getTicker(eq(symbol)))
                .thenThrow(
                        new ResourceNotFoundException(
                                ErrorCode.TRADING_PAIR_NOT_FOUND,
                                "Trading pair 'XYZ_USDT' is not supported"));

        mockMvc.perform(get("/ticker/XYZ_USDT").accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.status").value(404))
                .andExpect(jsonPath("$.code").value("TRADING_PAIR_NOT_FOUND"))
                .andExpect(jsonPath("$.message").value("Trading pair 'XYZ_USDT' is not supported"))
                .andExpect(jsonPath("$.path").value("/ticker/XYZ_USDT"))
                .andExpect(jsonPath("$.traceId").exists());
    }

    @Test
    @DisplayName("GET /ticker/{symbol} returns 404 when ticker is not yet available in cache")
    void getTickerBySymbol_cacheMiss_returns404ResourceNotFound() throws Exception {
        Symbol symbol = Symbol.of("BTC_USDT");
        when(tickerQueryService.getTicker(eq(symbol)))
                .thenThrow(
                        new ResourceNotFoundException(
                                ErrorCode.RESOURCE_NOT_FOUND,
                                "Market data ticker not yet available for symbol 'BTC_USDT'"));

        mockMvc.perform(get("/ticker/BTC_USDT").accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.status").value(404))
                .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"))
                .andExpect(
                        jsonPath("$.message")
                                .value(
                                        "Market data ticker not yet available for symbol 'BTC_USDT'"))
                .andExpect(jsonPath("$.path").value("/ticker/BTC_USDT"));
    }

    @Test
    @DisplayName("GET /ticker/{symbol} returns 500 when unhandled exception occurs")
    void getTickerBySymbol_unhandledException_returns500InternalServerError() throws Exception {
        when(tickerQueryService.getTicker(any()))
                .thenThrow(new RuntimeException("Simulated unexpected failure"));

        mockMvc.perform(get("/ticker/BTC_USDT").accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.status").value(500))
                .andExpect(jsonPath("$.code").value("INTERNAL_SERVER_ERROR"))
                .andExpect(jsonPath("$.message").value("An internal server error occurred"))
                .andExpect(jsonPath("$.path").value("/ticker/BTC_USDT"))
                .andExpect(jsonPath("$.traceId").exists());
    }

    @Test
    @DisplayName("GET /ticker/{symbol} error response propagates incoming X-Trace-Id header")
    void getTickerBySymbol_withXTraceIdHeader_propagatesTraceIdInError() throws Exception {
        mockMvc.perform(
                        get("/ticker/INVALID")
                                .header(HeaderConstants.X_TRACE_ID, "trace-abc-12345")
                                .accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.traceId").value("trace-abc-12345"));
    }

    private static TickerResponse createSampleTickerResponse(String symbol) {
        return new TickerResponse(
                symbol,
                new BigDecimal("65000.50"),
                new BigDecimal("1500.00"),
                new BigDecimal("2.36"),
                new BigDecimal("66000.00"),
                new BigDecimal("63200.00"),
                new BigDecimal("12345.67890000"),
                new BigDecimal("802469135.80"),
                new BigDecimal("65000.00"),
                new BigDecimal("65000.50"),
                1789722243000L);
    }
}
