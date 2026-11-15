package com.cryptoexchange.marketdata.controller;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.cryptoexchange.common.enums.ErrorCode;
import com.cryptoexchange.common.enums.OrderSide;
import com.cryptoexchange.common.exception.ResourceNotFoundException;
import com.cryptoexchange.common.model.Symbol;
import com.cryptoexchange.marketdata.dto.response.TradeResponse;
import com.cryptoexchange.marketdata.exception.MarketDataExceptionHandler;
import com.cryptoexchange.marketdata.service.TradeQueryService;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

@WebMvcTest(controllers = TradeController.class)
@Import(MarketDataExceptionHandler.class)
class TradeControllerTest {

    @Autowired private MockMvc mockMvc;

    @MockBean private TradeQueryService tradeQueryService;

    @Test
    @DisplayName("Constructor should reject null TradeQueryService")
    void constructor_nullChecks() {
        assertThatThrownBy(() -> new TradeController(null))
                .isInstanceOf(NullPointerException.class)
                .hasMessageContaining("tradeQueryService must not be null");
    }

    @Test
    @DisplayName("GET /trades/{symbol} returns 200 OK with default limit 50")
    void getRecentTrades_defaultLimit_returns200WithApiResponseEnvelope() throws Exception {
        Symbol symbol = Symbol.of("BTC_USDT");
        UUID tradeId = UUID.randomUUID();
        Instant now = Instant.parse("2026-10-13T03:30:00Z");

        TradeResponse trade =
                TradeResponse.of(
                        tradeId,
                        1001L,
                        "BTC_USDT",
                        new BigDecimal("65000.50"),
                        new BigDecimal("0.25000000"),
                        new BigDecimal("16250.12500000"),
                        now,
                        OrderSide.BUY);

        when(tradeQueryService.getRecentTrades(eq(symbol), eq(50))).thenReturn(List.of(trade));

        mockMvc.perform(get("/trades/BTC_USDT").accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data").isArray())
                .andExpect(jsonPath("$.data.length()").value(1))
                .andExpect(jsonPath("$.data[0].id").value(tradeId.toString()))
                .andExpect(jsonPath("$.data[0].sequence").value(1001))
                .andExpect(jsonPath("$.data[0].symbol").value("BTC_USDT"))
                .andExpect(jsonPath("$.data[0].price").value("65000.50"))
                .andExpect(jsonPath("$.data[0].quantity").value("0.25000000"))
                .andExpect(jsonPath("$.data[0].quoteQuantity").value("16250.12500000"))
                .andExpect(jsonPath("$.data[0].makerSide").value("BUY"))
                .andExpect(jsonPath("$.data[0].isBuyerMaker").value(true));

        verify(tradeQueryService).getRecentTrades(eq(symbol), eq(50));
    }

    @Test
    @DisplayName("GET /trades/{symbol}?limit=10 passes explicit limit")
    void getRecentTrades_explicitLimit_passesParamToService() throws Exception {
        Symbol symbol = Symbol.of("BTC_USDT");
        when(tradeQueryService.getRecentTrades(eq(symbol), eq(10))).thenReturn(List.of());

        mockMvc.perform(get("/trades/BTC_USDT?limit=10").accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data").isArray())
                .andExpect(jsonPath("$.data").isEmpty());

        verify(tradeQueryService).getRecentTrades(eq(symbol), eq(10));
    }

    @Test
    @DisplayName("GET /trades/{symbol} normalizes lowercase and hyphenated symbol")
    void getRecentTrades_lowercaseAndHyphen_normalizesAndCallsService() throws Exception {
        Symbol symbol = Symbol.of("BTC_USDT");
        when(tradeQueryService.getRecentTrades(eq(symbol), eq(50))).thenReturn(List.of());

        mockMvc.perform(get("/trades/btc-usdt").accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk());

        mockMvc.perform(get("/trades/btc_usdt").accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk());

        verify(tradeQueryService, times(2)).getRecentTrades(eq(symbol), eq(50));
    }

    @Test
    @DisplayName("GET /trades/{symbol} returns 400 Bad Request when symbol format is invalid")
    void getRecentTrades_invalidSymbolFormat_returns400() throws Exception {
        mockMvc.perform(get("/trades/INVALID_FORMAT_HERE").accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.code").value("INVALID_INPUT"));
    }

    @Test
    @DisplayName("GET /trades/{symbol} returns 404 when symbol is unsupported by service")
    void getRecentTrades_unsupportedSymbol_returns404() throws Exception {
        Symbol symbol = Symbol.of("SOL_USDT");
        when(tradeQueryService.getRecentTrades(eq(symbol), eq(50)))
                .thenThrow(
                        new ResourceNotFoundException(
                                ErrorCode.TRADING_PAIR_NOT_FOUND,
                                "Trading pair 'SOL_USDT' is not supported"));

        mockMvc.perform(get("/trades/SOL_USDT").accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.status").value(404))
                .andExpect(jsonPath("$.code").value("TRADING_PAIR_NOT_FOUND"))
                .andExpect(jsonPath("$.message").value("Trading pair 'SOL_USDT' is not supported"));
    }

    @Test
    @DisplayName("GET /trades/{symbol} returns 400 when limit is out of bounds")
    void getRecentTrades_invalidLimit_returns400() throws Exception {
        Symbol symbol = Symbol.of("BTC_USDT");
        when(tradeQueryService.getRecentTrades(eq(symbol), eq(0)))
                .thenThrow(
                        new IllegalArgumentException(
                                "Query parameter 'limit' must be between 1 and 500 (received 0)"));

        mockMvc.perform(get("/trades/BTC_USDT?limit=0").accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.code").value("INVALID_INPUT"))
                .andExpect(
                        jsonPath("$.message")
                                .value(
                                        "Query parameter 'limit' must be between 1 and 500 (received 0)"));
    }
}
