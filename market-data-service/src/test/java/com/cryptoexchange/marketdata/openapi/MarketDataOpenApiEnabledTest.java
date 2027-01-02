package com.cryptoexchange.marketdata.openapi;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.cryptoexchange.marketdata.service.DepthQueryService;
import com.cryptoexchange.marketdata.service.KlineQueryService;
import com.cryptoexchange.marketdata.service.TickerQueryService;
import com.cryptoexchange.marketdata.service.TradeQueryService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest(
        classes = MarketDataOpenApiTestConfig.class,
        properties = {"API_DOCS_ENABLED=true"})
@AutoConfigureMockMvc
class MarketDataOpenApiEnabledTest {

    private static final String ERROR_SCHEMA_REF = "#/components/schemas/ApiErrorResponse";

    @Autowired private MockMvc mockMvc;

    @Autowired private ObjectMapper objectMapper;

    @MockBean private TickerQueryService tickerQueryService;

    @MockBean private TradeQueryService tradeQueryService;

    @MockBean private KlineQueryService klineQueryService;

    @MockBean private DepthQueryService depthQueryService;

    @Test
    @DisplayName(
            "GET /v3/api-docs/external returns 200 OK with canonical Gateway paths, deterministic"
                    + " servers, and zero authentication requirements")
    void externalSpec_normalizesPathsAndOmitsBearerAuth() throws Exception {
        JsonNode root = fetchExternalSpec();

        assertThat(root.path("info").path("title").asText()).isEqualTo("Market Data Service API");
        assertThat(root.path("info").path("version").asText()).isEqualTo("v1");
        assertThat(root.path("info").path("description").asText()).isNotBlank();

        // Deterministic servers
        JsonNode servers = root.path("servers");
        assertThat(servers).hasSize(2);
        assertThat(servers.get(0).path("url").asText()).isEqualTo("/");
        assertThat(servers.get(1).path("url").asText()).isEqualTo("http://localhost:8080");

        // All stripped-only routes normalized to canonical /api/v1/market/... paths in sorted order
        List<String> paths = new ArrayList<>();
        root.path("paths").fieldNames().forEachRemaining(paths::add);
        assertThat(paths)
                .containsExactly(
                        "/api/v1/market/depth/{symbol}",
                        "/api/v1/market/klines/{symbol}",
                        "/api/v1/market/ticker",
                        "/api/v1/market/ticker/{symbol}",
                        "/api/v1/market/trades/{symbol}");

        // Global BearerAuth omitted; no security on root or any operation
        assertThat(root.has("security")).isFalse();
        assertThat(root.path("components").path("securitySchemes").has("BearerAuth")).isFalse();
        for (String path : paths) {
            JsonNode getOp = root.path("paths").path(path).path("get");
            assertThat(getOp.isMissingNode()).isFalse();
            assertThat(getOp.has("security")).isFalse();
            assertThat(getOp.path("tags")).isNotEmpty();
            assertThat(getOp.path("summary").asText()).isNotBlank();
        }
    }

    @Test
    @DisplayName(
            "External spec attaches standard 400/500 $refs, omits 401, and includes domain 404/503"
                    + " @ApiError responses")
    void externalSpec_documentsStandardAndDomainErrors() throws Exception {
        JsonNode root = fetchExternalSpec();

        // Shared components present
        JsonNode schemas = root.path("components").path("schemas");
        assertThat(schemas.has("ApiErrorResponse")).isTrue();
        assertThat(schemas.has("ValidationError")).isTrue();
        assertThat(schemas.has("PaginationMeta")).isTrue();

        List<String> allPaths =
                List.of(
                        "/api/v1/market/depth/{symbol}",
                        "/api/v1/market/klines/{symbol}",
                        "/api/v1/market/ticker",
                        "/api/v1/market/ticker/{symbol}",
                        "/api/v1/market/trades/{symbol}");

        for (String path : allPaths) {
            JsonNode responses = root.path("paths").path(path).path("get").path("responses");
            assertThat(responses.has("200")).isTrue();
            assertThat(responses.path("400").path("$ref").asText())
                    .isEqualTo("#/components/responses/BadRequest");
            assertThat(responses.path("500").path("$ref").asText())
                    .isEqualTo("#/components/responses/InternalServerError");
            assertThat(responses.has("401")).isFalse();
        }

        // GET /ticker has no 404 or 503 @ApiError
        JsonNode allTickersResponses =
                root.path("paths").path("/api/v1/market/ticker").path("get").path("responses");
        assertThat(allTickersResponses.has("404")).isFalse();
        assertThat(allTickersResponses.has("503")).isFalse();

        // GET /ticker/{symbol} declares 404 (TRADING_PAIR_NOT_FOUND, RESOURCE_NOT_FOUND) and 503
        JsonNode tickerBySymbolResponses =
                root.path("paths")
                        .path("/api/v1/market/ticker/{symbol}")
                        .path("get")
                        .path("responses");
        assertErrorResponse(
                tickerBySymbolResponses.path("404"),
                "TRADING_PAIR_NOT_FOUND",
                "RESOURCE_NOT_FOUND");
        assertErrorResponse(tickerBySymbolResponses.path("503"), "SERVICE_UNAVAILABLE");

        // GET /depth/{symbol} declares 404 (TRADING_PAIR_NOT_FOUND) and 503 (SERVICE_UNAVAILABLE)
        JsonNode depthResponses =
                root.path("paths")
                        .path("/api/v1/market/depth/{symbol}")
                        .path("get")
                        .path("responses");
        assertErrorResponse(depthResponses.path("404"), "TRADING_PAIR_NOT_FOUND");
        assertErrorResponse(depthResponses.path("503"), "SERVICE_UNAVAILABLE");

        // GET /trades/{symbol} and GET /klines/{symbol} declare 404 (TRADING_PAIR_NOT_FOUND)
        assertErrorResponse(
                root.path("paths")
                        .path("/api/v1/market/trades/{symbol}")
                        .path("get")
                        .path("responses")
                        .path("404"),
                "TRADING_PAIR_NOT_FOUND");
        assertErrorResponse(
                root.path("paths")
                        .path("/api/v1/market/klines/{symbol}")
                        .path("get")
                        .path("responses")
                        .path("404"),
                "TRADING_PAIR_NOT_FOUND");
    }

    @Test
    @DisplayName(
            "External spec documents BTC_USDT symbol examples, BigDecimal string fields, valid"
                    + " candle intervals, and Binance-compatible Kline array payload")
    void externalSpec_documentsParametersAndDtoSchemas() throws Exception {
        JsonNode root = fetchExternalSpec();

        // Verify BTC_USDT symbol examples on all four symbol endpoints
        for (String path :
                List.of(
                        "/api/v1/market/ticker/{symbol}",
                        "/api/v1/market/trades/{symbol}",
                        "/api/v1/market/klines/{symbol}",
                        "/api/v1/market/depth/{symbol}")) {
            JsonNode symbolParam = findParameter(root, path, "symbol");
            assertThat(symbolParam.path("in").asText()).isEqualTo("path");
            assertThat(symbolParam.path("required").asBoolean()).isTrue();
            assertThat(symbolParam.path("example").asText()).isEqualTo("BTC_USDT");
            assertThat(symbolParam.path("schema").path("example").asText()).isEqualTo("BTC_USDT");
        }

        // Verify Candle Interval parameter values and example
        JsonNode intervalParam = findParameter(root, "/api/v1/market/klines/{symbol}", "interval");
        assertThat(intervalParam.path("in").asText()).isEqualTo("query");
        assertThat(intervalParam.path("required").asBoolean()).isTrue();
        assertThat(intervalParam.path("example").asText()).isEqualTo("1m");
        assertThat(intervalParam.path("schema").path("enum"))
                .extracting(JsonNode::asText)
                .containsExactly("1m", "5m", "15m", "1h", "4h", "1d");

        // Verify BigDecimal @JsonFormat(shape = STRING) fields in TickerResponse
        JsonNode tickerProps =
                root.path("components").path("schemas").path("TickerResponse").path("properties");
        assertThat(tickerProps.path("symbol").path("example").asText()).isEqualTo("BTC_USDT");
        for (String field :
                List.of(
                        "lastPrice",
                        "priceChange",
                        "priceChangePercent",
                        "highPrice",
                        "lowPrice",
                        "volume",
                        "quoteVolume",
                        "bestBid",
                        "bestAsk")) {
            JsonNode prop = tickerProps.path(field);
            assertThat(prop.path("type").asText())
                    .as("TickerResponse.%s", field)
                    .isEqualTo("string");
            assertThat(prop.has("format")).as("TickerResponse.%s format", field).isFalse();
            assertThat(prop.path("example").asText())
                    .as("TickerResponse.%s example", field)
                    .isNotBlank();
        }

        // Verify BigDecimal @JsonFormat(shape = STRING) and Symbol fields in TradeResponse
        JsonNode tradeProps =
                root.path("components").path("schemas").path("TradeResponse").path("properties");
        assertThat(tradeProps.path("symbol").path("type").asText()).isEqualTo("string");
        assertThat(tradeProps.path("symbol").path("example").asText()).isEqualTo("BTC_USDT");
        for (String field : List.of("price", "quantity", "quoteQuantity")) {
            JsonNode prop = tradeProps.path(field);
            assertThat(prop.path("type").asText())
                    .as("TradeResponse.%s", field)
                    .isEqualTo("string");
            assertThat(prop.has("format")).as("TradeResponse.%s format", field).isFalse();
            assertThat(prop.path("example").asText())
                    .as("TradeResponse.%s example", field)
                    .isNotBlank();
        }

        // Verify KlineResponse documents the 12-element Binance array payload
        JsonNode klineItemSchema =
                root.path("components")
                        .path("schemas")
                        .path("ApiResponseListKlineResponse")
                        .path("properties")
                        .path("data")
                        .path("items");
        assertThat(klineItemSchema.path("type").asText()).isEqualTo("array");
        assertThat(klineItemSchema.path("description").asText()).contains("12-element");
        assertThat(klineItemSchema.path("example").isArray()).isTrue();
        assertThat(klineItemSchema.path("example")).hasSize(12);
        assertThat(klineItemSchema.path("example").get(1).asText()).isEqualTo("65000.00");

        // Verify DepthResponse documents bids, asks, and lastUpdateId
        JsonNode depthProps =
                root.path("components").path("schemas").path("DepthResponse").path("properties");
        assertThat(depthProps.path("bids").path("type").asText()).isEqualTo("array");
        assertThat(depthProps.path("bids").path("example").isArray()).isTrue();
        assertThat(depthProps.path("asks").path("type").asText()).isEqualTo("array");
        assertThat(depthProps.path("asks").path("example").isArray()).isTrue();
        assertThat(depthProps.path("lastUpdateId").path("type").asText()).isEqualTo("integer");
    }

    @Test
    @DisplayName("GET /v3/api-docs/internal returns 404 because service has no internal endpoints")
    void internalSpec_isNotRegistered() throws Exception {
        mockMvc.perform(get("/v3/api-docs/internal")).andExpect(status().isNotFound());
    }

    private JsonNode fetchExternalSpec() throws Exception {
        String json =
                mockMvc.perform(get("/v3/api-docs/external"))
                        .andExpect(status().isOk())
                        .andReturn()
                        .getResponse()
                        .getContentAsString();
        return objectMapper.readTree(json);
    }

    private static void assertErrorResponse(JsonNode responseNode, String... expectedCodes) {
        assertThat(responseNode.isMissingNode()).isFalse();
        assertThat(
                        responseNode
                                .path("content")
                                .path("application/json")
                                .path("schema")
                                .path("$ref")
                                .asText())
                .isEqualTo(ERROR_SCHEMA_REF);
        assertThat(responseNode.path("x-error-codes"))
                .extracting(JsonNode::asText)
                .containsExactly(expectedCodes);
    }

    private static JsonNode findParameter(JsonNode root, String path, String parameterName) {
        JsonNode parameters = root.path("paths").path(path).path("get").path("parameters");
        for (JsonNode param : parameters) {
            if (parameterName.equals(param.path("name").asText())) {
                return param;
            }
        }
        throw new AssertionError(
                "Expected parameter '" + parameterName + "' not found on path " + path);
    }
}
