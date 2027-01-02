package com.cryptoexchange.marketdata.openapi;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.cryptoexchange.marketdata.service.DepthQueryService;
import com.cryptoexchange.marketdata.service.KlineQueryService;
import com.cryptoexchange.marketdata.service.TickerQueryService;
import com.cryptoexchange.marketdata.service.TradeQueryService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest(classes = MarketDataOpenApiTestConfig.class)
@AutoConfigureMockMvc
class MarketDataOpenApiDisabledTest {

    @Autowired private MockMvc mockMvc;

    @MockBean private TickerQueryService tickerQueryService;

    @MockBean private TradeQueryService tradeQueryService;

    @MockBean private KlineQueryService klineQueryService;

    @MockBean private DepthQueryService depthQueryService;

    @Test
    @DisplayName(
            "API docs fail closed by default (API_DOCS_ENABLED=false): /v3/api-docs/external and"
                    + " /v3/api-docs/internal return 404")
    void apiDocsEndpoints_disabledByDefault_return404() throws Exception {
        mockMvc.perform(get("/v3/api-docs/external")).andExpect(status().isNotFound());
        mockMvc.perform(get("/v3/api-docs/internal")).andExpect(status().isNotFound());
        mockMvc.perform(get("/v3/api-docs")).andExpect(status().isNotFound());
    }
}
