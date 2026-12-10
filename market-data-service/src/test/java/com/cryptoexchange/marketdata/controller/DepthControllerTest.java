package com.cryptoexchange.marketdata.controller;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.cryptoexchange.common.enums.ErrorCode;
import com.cryptoexchange.common.exception.ResourceNotFoundException;
import com.cryptoexchange.common.model.Symbol;
import com.cryptoexchange.marketdata.dto.response.DepthResponse;
import com.cryptoexchange.marketdata.exception.MarketDataExceptionHandler;
import com.cryptoexchange.marketdata.exception.ServiceUnavailableException;
import com.cryptoexchange.marketdata.service.DepthQueryService;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

@WebMvcTest(controllers = DepthController.class)
@Import(MarketDataExceptionHandler.class)
class DepthControllerTest {

    @Autowired private MockMvc mockMvc;

    @MockBean private DepthQueryService depthQueryService;

    @Test
    @DisplayName("Constructor should reject null DepthQueryService")
    void constructor_nullChecks() {
        assertThatThrownBy(() -> new DepthController(null))
                .isInstanceOf(NullPointerException.class)
                .hasMessageContaining("depthQueryService must not be null");
    }

    @Test
    @DisplayName(
            "GET /depth/{symbol} uses default limit 20 and returns DepthResponse in ApiResponse")
    void getDepth_defaultLimit_returns200WithDepthResponse() throws Exception {
        Symbol symbol = Symbol.of("BTC_USDT");
        DepthResponse response =
                new DepthResponse(
                        List.of(List.of("65000.00", "1.50000")),
                        List.of(List.of("65000.50", "0.75000")),
                        123456L);
        when(depthQueryService.getDepth(eq(symbol), eq(20))).thenReturn(response);

        mockMvc.perform(get("/depth/BTC_USDT").accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.lastUpdateId").value(123456L))
                .andExpect(jsonPath("$.data.bids[0][0]").value("65000.00"))
                .andExpect(jsonPath("$.data.bids[0][1]").value("1.50000"))
                .andExpect(jsonPath("$.data.asks[0][0]").value("65000.50"))
                .andExpect(jsonPath("$.data.asks[0][1]").value("0.75000"))
                .andExpect(jsonPath("$.data.symbol").doesNotExist())
                .andExpect(jsonPath("$.data.timestamp").doesNotExist());

        verify(depthQueryService).getDepth(eq(symbol), eq(20));
    }

    @Test
    @DisplayName("GET /depth/{symbol}?limit=5 forwards explicit limit to service")
    void getDepth_explicitLimit_forwardsLimit() throws Exception {
        Symbol symbol = Symbol.of("ETH_USDT");
        DepthResponse response = new DepthResponse(List.of(), List.of(), 777L);
        when(depthQueryService.getDepth(eq(symbol), eq(5))).thenReturn(response);

        mockMvc.perform(
                        get("/depth/ETH_USDT")
                                .param("limit", "5")
                                .accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.lastUpdateId").value(777L))
                .andExpect(jsonPath("$.data.bids").isEmpty())
                .andExpect(jsonPath("$.data.asks").isEmpty());

        verify(depthQueryService).getDepth(eq(symbol), eq(5));
    }

    @Test
    @DisplayName("GET /depth/{symbol} normalizes lowercase and hyphenated symbols")
    void getDepth_lowercaseAndHyphen_normalizesSymbol() throws Exception {
        Symbol symbol = Symbol.of("BTC_USDT");
        DepthResponse response = new DepthResponse(List.of(), List.of(), 10L);
        when(depthQueryService.getDepth(eq(symbol), eq(20))).thenReturn(response);

        mockMvc.perform(get("/depth/btc_usdt").accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk());
        mockMvc.perform(get("/depth/BTC-USDT").accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk());

        verify(depthQueryService, times(2)).getDepth(eq(symbol), eq(20));
    }

    @Test
    @DisplayName("GET /depth/{symbol} returns 400 INVALID_INPUT when symbol format is invalid")
    void getDepth_invalidSymbolFormat_returns400() throws Exception {
        mockMvc.perform(get("/depth/INVALID_FORMAT_HERE").accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.code").value("INVALID_INPUT"));

        verifyNoInteractions(depthQueryService);
    }

    @Test
    @DisplayName("GET /depth/{symbol} returns 400 INVALID_INPUT when limit is non-numeric")
    void getDepth_nonNumericLimit_returns400() throws Exception {
        mockMvc.perform(get("/depth/BTC_USDT?limit=abc").accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.code").value("INVALID_INPUT"))
                .andExpect(
                        jsonPath("$.message")
                                .value("Invalid value 'abc' for query parameter 'limit'"));

        verifyNoInteractions(depthQueryService);
    }

    @Test
    @DisplayName("GET /depth/{symbol} returns 400 INVALID_INPUT when limit is out of bounds")
    void getDepth_outOfBoundsLimit_returns400() throws Exception {
        Symbol symbol = Symbol.of("BTC_USDT");
        when(depthQueryService.getDepth(eq(symbol), eq(25)))
                .thenThrow(
                        new IllegalArgumentException(
                                "Query parameter 'limit' must be between 1 and 20 (received 25)"));

        mockMvc.perform(get("/depth/BTC_USDT?limit=25").accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.code").value("INVALID_INPUT"))
                .andExpect(
                        jsonPath("$.message")
                                .value(
                                        "Query parameter 'limit' must be between 1 and 20 (received 25)"));
    }

    @Test
    @DisplayName("GET /depth/{symbol} returns 404 when symbol is unsupported")
    void getDepth_unsupportedSymbol_returns404() throws Exception {
        Symbol symbol = Symbol.of("SOL_USDT");
        when(depthQueryService.getDepth(eq(symbol), eq(20)))
                .thenThrow(
                        new ResourceNotFoundException(
                                ErrorCode.TRADING_PAIR_NOT_FOUND,
                                "Trading pair 'SOL_USDT' is not supported"));

        mockMvc.perform(get("/depth/SOL_USDT").accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.status").value(404))
                .andExpect(jsonPath("$.code").value("TRADING_PAIR_NOT_FOUND"))
                .andExpect(jsonPath("$.message").value("Trading pair 'SOL_USDT' is not supported"));
    }

    @Test
    @DisplayName("GET /depth/{symbol} returns 503 when depth snapshot is not yet cached")
    void getDepth_cacheMiss_returns503() throws Exception {
        Symbol symbol = Symbol.of("BTC_USDT");
        when(depthQueryService.getDepth(eq(symbol), eq(20)))
                .thenThrow(
                        new ServiceUnavailableException(
                                "Market data depth is initializing for symbol 'BTC_USDT'"));

        mockMvc.perform(get("/depth/BTC_USDT").accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.status").value(503))
                .andExpect(jsonPath("$.code").value("SERVICE_UNAVAILABLE"))
                .andExpect(
                        jsonPath("$.message")
                                .value("Market data depth is initializing for symbol 'BTC_USDT'"));
    }

    @Test
    @DisplayName("GET /depth/{symbol} returns 503 when Redis/data store throws DataAccessException")
    void getDepth_dataAccessException_returns503() throws Exception {
        Symbol symbol = Symbol.of("BTC_USDT");
        when(depthQueryService.getDepth(eq(symbol), eq(20)))
                .thenThrow(new QueryTimeoutException("Redis command timed out"));

        mockMvc.perform(get("/depth/BTC_USDT").accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.status").value(503))
                .andExpect(jsonPath("$.code").value("SERVICE_UNAVAILABLE"))
                .andExpect(
                        jsonPath("$.message")
                                .value("Market data service is temporarily unavailable"))
                .andExpect(jsonPath("$.path").value("/depth/BTC_USDT"))
                .andExpect(jsonPath("$.traceId").exists());
    }
}
