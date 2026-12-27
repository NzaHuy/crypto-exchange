package com.cryptoexchange.trading.controller;

import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.cryptoexchange.common.enums.ErrorCode;
import com.cryptoexchange.common.exception.ResourceNotFoundException;
import com.cryptoexchange.trading.config.SecurityConfig;
import com.cryptoexchange.trading.domain.TradingPairStatus;
import com.cryptoexchange.trading.dto.TradingPairResponse;
import com.cryptoexchange.trading.security.Http401AuthenticationEntryPoint;
import com.cryptoexchange.trading.security.Http403AccessDeniedHandler;
import com.cryptoexchange.trading.service.TradingPairService;
import java.math.BigDecimal;
import java.util.Collections;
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

@WebMvcTest(TradingPairController.class)
@Import({
    SecurityConfig.class,
    Http401AuthenticationEntryPoint.class,
    Http403AccessDeniedHandler.class
})
class TradingPairControllerTest {

    @Autowired private MockMvc mockMvc;

    @MockBean private TradingPairService tradingPairService;

    @Test
    @DisplayName(
            "GET /pairs returns 200 OK with ApiResponse envelope and string-formatted BigDecimals")
    void shouldReturnActiveTradingPairsOnGetPairs() throws Exception {
        UUID btcId = UUID.fromString("01930000-0000-7000-8000-000000000001");
        TradingPairResponse btcResponse = createBtcResponse(btcId);

        when(tradingPairService.getActiveTradingPairs()).thenReturn(List.of(btcResponse));

        mockMvc.perform(get("/pairs").accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(content().contentType(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.data").isArray())
                .andExpect(jsonPath("$.data.length()").value(1))
                .andExpect(jsonPath("$.data[0].id").value(btcId.toString()))
                .andExpect(jsonPath("$.data[0].symbol").value("BTC_USDT"))
                .andExpect(jsonPath("$.data[0].displaySymbol").value("BTC/USDT"))
                .andExpect(jsonPath("$.data[0].baseAsset").value("BTC"))
                .andExpect(jsonPath("$.data[0].quoteAsset").value("USDT"))
                .andExpect(jsonPath("$.data[0].status").value("TRADING"))
                .andExpect(jsonPath("$.data[0].pricePrecision").value(2))
                .andExpect(jsonPath("$.data[0].quantityPrecision").value(5))
                .andExpect(jsonPath("$.data[0].tickSize").value("0.01000000"))
                .andExpect(jsonPath("$.data[0].stepSize").value("0.00001000"))
                .andExpect(jsonPath("$.data[0].minQuantity").value("0.00001000"))
                .andExpect(jsonPath("$.data[0].maxQuantity").value("100.00000000"))
                .andExpect(jsonPath("$.data[0].minPrice").value("1000.00000000"))
                .andExpect(jsonPath("$.data[0].maxPrice").value("1000000.00000000"))
                .andExpect(jsonPath("$.data[0].minNotional").value("5.00000000"))
                .andExpect(jsonPath("$.data[0].makerFeeRate").value("0.001000"))
                .andExpect(jsonPath("$.data[0].takerFeeRate").value("0.001000"));

        verify(tradingPairService).getActiveTradingPairs();
    }

    @Test
    @DisplayName("GET /pairs returns empty array inside ApiResponse envelope when no pairs active")
    void shouldReturnEmptyListWhenNoPairsActive() throws Exception {
        when(tradingPairService.getActiveTradingPairs()).thenReturn(Collections.emptyList());

        mockMvc.perform(get("/pairs").accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data").isArray())
                .andExpect(jsonPath("$.data").isEmpty());

        verify(tradingPairService).getActiveTradingPairs();
    }

    @Test
    @DisplayName("GET /pairs/{symbol} returns 200 OK with single pair in ApiResponse envelope")
    void shouldReturnSingleTradingPairOnGetPairBySymbol() throws Exception {
        UUID btcId = UUID.fromString("01930000-0000-7000-8000-000000000001");
        TradingPairResponse btcResponse = createBtcResponse(btcId);

        when(tradingPairService.getTradingPairBySymbol("BTC_USDT")).thenReturn(btcResponse);

        mockMvc.perform(get("/pairs/BTC_USDT").accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(content().contentType(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.data.id").value(btcId.toString()))
                .andExpect(jsonPath("$.data.symbol").value("BTC_USDT"))
                .andExpect(jsonPath("$.data.displaySymbol").value("BTC/USDT"))
                .andExpect(jsonPath("$.data.baseAsset").value("BTC"))
                .andExpect(jsonPath("$.data.quoteAsset").value("USDT"))
                .andExpect(jsonPath("$.data.status").value("TRADING"))
                .andExpect(jsonPath("$.data.pricePrecision").value(2))
                .andExpect(jsonPath("$.data.quantityPrecision").value(5))
                .andExpect(jsonPath("$.data.tickSize").value("0.01000000"))
                .andExpect(jsonPath("$.data.stepSize").value("0.00001000"))
                .andExpect(jsonPath("$.data.minQuantity").value("0.00001000"))
                .andExpect(jsonPath("$.data.maxQuantity").value("100.00000000"))
                .andExpect(jsonPath("$.data.minPrice").value("1000.00000000"))
                .andExpect(jsonPath("$.data.maxPrice").value("1000000.00000000"))
                .andExpect(jsonPath("$.data.minNotional").value("5.00000000"))
                .andExpect(jsonPath("$.data.makerFeeRate").value("0.001000"))
                .andExpect(jsonPath("$.data.takerFeeRate").value("0.001000"));

        verify(tradingPairService).getTradingPairBySymbol("BTC_USDT");
    }

    @Test
    @DisplayName("GET /pairs/{symbol} delegates unnormalized symbol directly to query service")
    void shouldDelegateUnnormalizedSymbolToService() throws Exception {
        UUID btcId = UUID.fromString("01930000-0000-7000-8000-000000000001");
        TradingPairResponse btcResponse = createBtcResponse(btcId);

        when(tradingPairService.getTradingPairBySymbol("btc-usdt")).thenReturn(btcResponse);

        mockMvc.perform(get("/pairs/btc-usdt").accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.symbol").value("BTC_USDT"));

        verify(tradingPairService).getTradingPairBySymbol("btc-usdt");
    }

    private TradingPairResponse createBtcResponse(UUID id) {
        return new TradingPairResponse(
                id,
                "BTC_USDT",
                "BTC/USDT",
                "BTC",
                "USDT",
                TradingPairStatus.TRADING,
                2,
                5,
                new BigDecimal("0.01000000"),
                new BigDecimal("0.00001000"),
                new BigDecimal("0.00001000"),
                new BigDecimal("100.00000000"),
                new BigDecimal("1000.00000000"),
                new BigDecimal("1000000.00000000"),
                new BigDecimal("5.00000000"),
                new BigDecimal("0.001000"),
                new BigDecimal("0.001000"));
    }

    @Test
    @DisplayName(
            "GET /pairs/{symbol} returns 404 with RFC 7807 problem details when pair not found")
    void shouldReturn404ProblemDetailsWhenPairNotFound() throws Exception {
        when(tradingPairService.getTradingPairBySymbol("UNKNOWN_PAIR"))
                .thenThrow(
                        new ResourceNotFoundException(
                                ErrorCode.TRADING_PAIR_NOT_FOUND,
                                "Trading pair not found: UNKNOWN_PAIR"));

        mockMvc.perform(get("/pairs/UNKNOWN_PAIR").accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isNotFound())
                .andExpect(content().contentType(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.status").value(404))
                .andExpect(jsonPath("$.code").value("TRADING_PAIR_NOT_FOUND"))
                .andExpect(jsonPath("$.message").value("Trading pair not found: UNKNOWN_PAIR"))
                .andExpect(jsonPath("$.path").value("/pairs/UNKNOWN_PAIR"))
                .andExpect(jsonPath("$.traceId").isNotEmpty());

        verify(tradingPairService).getTradingPairBySymbol("UNKNOWN_PAIR");
    }
}
