package com.cryptoexchange.gateway.websocket.handler;

import static org.assertj.core.api.Assertions.assertThat;

import com.cryptoexchange.gateway.websocket.model.JsonRpcError;
import com.cryptoexchange.gateway.websocket.registry.DefaultWebSocketSubscriptionRegistry;
import com.cryptoexchange.gateway.websocket.registry.WebSocketSubscriptionRegistry;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Sinks;

class JsonRpcProtocolHandlerTest {

    private ObjectMapper objectMapper;
    private WebSocketSubscriptionRegistry registry;
    private JsonRpcProtocolHandler handler;

    @BeforeEach
    void setUp() {
        objectMapper = new ObjectMapper();
        registry = new DefaultWebSocketSubscriptionRegistry(objectMapper);
        handler = new JsonRpcProtocolHandler(objectMapper, registry);

        Sinks.Many<String> sink = Sinks.many().multicast().onBackpressureBuffer(512, false);
        registry.registerSession("session-1", sink);
    }

    @Test
    @DisplayName("Should return PARSE_ERROR (-32700) for malformed JSON")
    void shouldReturnParseErrorForMalformedJson() throws Exception {
        String response = handler.handle("session-1", "{invalid json");

        JsonNode node = objectMapper.readTree(response);
        assertThat(node.get("error").get("code").asInt()).isEqualTo(JsonRpcError.PARSE_ERROR);
        assertThat(node.get("id").isNull()).isTrue();
    }

    @Test
    @DisplayName("Should return INVALID_REQUEST (-32600) when payload is not a JSON object")
    void shouldReturnInvalidRequestWhenPayloadNotObject() throws Exception {
        String response = handler.handle("session-1", "\"string-payload\"");
        JsonNode node = objectMapper.readTree(response);
        assertThat(node.get("error").get("code").asInt()).isEqualTo(JsonRpcError.INVALID_REQUEST);

        String arrayResponse = handler.handle("session-1", "[]");
        JsonNode arrayNode = objectMapper.readTree(arrayResponse);
        assertThat(arrayNode.get("error").get("code").asInt())
                .isEqualTo(JsonRpcError.INVALID_REQUEST);
    }

    @Test
    @DisplayName("Should return INVALID_REQUEST (-32600) when method is missing or invalid")
    void shouldReturnInvalidRequestWhenMethodMissingOrInvalid() throws Exception {
        String missingMethod = handler.handle("session-1", "{\"id\":1}");
        JsonNode missingNode = objectMapper.readTree(missingMethod);
        assertThat(missingNode.get("error").get("code").asInt())
                .isEqualTo(JsonRpcError.INVALID_REQUEST);
        assertThat(missingNode.get("id").asLong()).isEqualTo(1L);

        String nonTextMethod = handler.handle("session-1", "{\"method\":123,\"id\":2}");
        JsonNode nonTextNode = objectMapper.readTree(nonTextMethod);
        assertThat(nonTextNode.get("error").get("code").asInt())
                .isEqualTo(JsonRpcError.INVALID_REQUEST);
        assertThat(nonTextNode.get("id").asLong()).isEqualTo(2L);
    }

    @Test
    @DisplayName("Should return METHOD_NOT_FOUND (-32601) for unknown method")
    void shouldReturnMethodNotFoundForUnknownMethod() throws Exception {
        String response = handler.handle("session-1", "{\"method\":\"UNKNOWN\",\"id\":2}");

        JsonNode node = objectMapper.readTree(response);
        assertThat(node.get("error").get("code").asInt()).isEqualTo(JsonRpcError.METHOD_NOT_FOUND);
        assertThat(node.get("id").asLong()).isEqualTo(2L);
    }

    @Test
    @DisplayName("Should handle PING and respond with PONG")
    void shouldHandlePingAndRespondWithPong() throws Exception {
        String response = handler.handle("session-1", "{\"method\":\"PING\",\"id\":3}");

        JsonNode node = objectMapper.readTree(response);
        assertThat(node.get("result").asText()).isEqualTo("PONG");
        assertThat(node.get("id").asLong()).isEqualTo(3L);
        assertThat(node.has("error")).isFalse();
    }

    @Test
    @DisplayName("Should handle SUBSCRIBE and add streams to active subscriptions")
    void shouldHandleSubscribeSuccessfully() throws Exception {
        String subPayload =
                "{\"method\":\"SUBSCRIBE\",\"params\":[\"btcusdt@trade\",\"btcusdt@ticker\"],\"id\":4}";
        String response = handler.handle("session-1", subPayload);

        JsonNode node = objectMapper.readTree(response);
        assertThat(node.get("result").isNull()).isTrue();
        assertThat(node.get("id").asLong()).isEqualTo(4L);
        assertThat(registry.getSubscriptions("session-1"))
                .containsExactly("btcusdt@ticker", "btcusdt@trade");
    }

    @Test
    @DisplayName("Should support multi-part stream names and String IDs")
    void shouldSupportMultiPartStreamNamesAndStringIds() throws Exception {
        String subPayload =
                "{\"method\":\"SUBSCRIBE\",\"params\":[\"btcusdt@depth@100ms\"],\"id\":\"client-req-abc\"}";
        String response = handler.handle("session-1", subPayload);

        JsonNode node = objectMapper.readTree(response);
        assertThat(node.get("result").isNull()).isTrue();
        assertThat(node.get("id").asText()).isEqualTo("client-req-abc");
        assertThat(registry.getSubscriptions("session-1")).contains("btcusdt@depth@100ms");
    }

    @Test
    @DisplayName("Should return INVALID_PARAMS (-32602) for invalid stream format")
    void shouldReturnInvalidParamsForInvalidStreamFormat() throws Exception {
        String subPayload =
                "{\"method\":\"SUBSCRIBE\",\"params\":[\"invalid_stream_without_at\"],\"id\":5}";
        String response = handler.handle("session-1", subPayload);

        JsonNode node = objectMapper.readTree(response);
        assertThat(node.get("error").get("code").asInt()).isEqualTo(JsonRpcError.INVALID_PARAMS);
        assertThat(node.get("error").get("message").asText()).contains("Invalid stream format");
        assertThat(node.get("id").asLong()).isEqualTo(5L);
    }

    @Test
    @DisplayName("Should return INVALID_PARAMS (-32602) when params is empty, missing, or invalid")
    void shouldReturnInvalidParamsWhenParamsEmptyOrInvalid() throws Exception {
        // empty params
        String emptyParams =
                handler.handle("session-1", "{\"method\":\"SUBSCRIBE\",\"params\":[],\"id\":6}");
        JsonNode emptyNode = objectMapper.readTree(emptyParams);
        assertThat(emptyNode.get("error").get("code").asInt())
                .isEqualTo(JsonRpcError.INVALID_PARAMS);

        // missing params
        String missingParams = handler.handle("session-1", "{\"method\":\"SUBSCRIBE\",\"id\":6}");
        JsonNode missingNode = objectMapper.readTree(missingParams);
        assertThat(missingNode.get("error").get("code").asInt())
                .isEqualTo(JsonRpcError.INVALID_PARAMS);

        // params is not array
        String notArray =
                handler.handle(
                        "session-1",
                        "{\"method\":\"SUBSCRIBE\",\"params\":\"not-array\",\"id\":6}");
        JsonNode notArrayNode = objectMapper.readTree(notArray);
        assertThat(notArrayNode.get("error").get("code").asInt())
                .isEqualTo(JsonRpcError.INVALID_PARAMS);

        // params contains non-text elements
        String nonText =
                handler.handle("session-1", "{\"method\":\"SUBSCRIBE\",\"params\":[123],\"id\":6}");
        JsonNode nonTextNode = objectMapper.readTree(nonText);
        assertThat(nonTextNode.get("error").get("code").asInt())
                .isEqualTo(JsonRpcError.INVALID_PARAMS);
    }

    @Test
    @DisplayName("Should return INVALID_PARAMS (-32602) when subscription limit is exceeded")
    void shouldReturnInvalidParamsWhenSubscriptionLimitExceeded() throws Exception {
        List<String> streams = new ArrayList<>();
        for (int i = 0; i < GatewayWebSocketProperties.DEFAULT_MAX_SUBSCRIPTIONS; i++) {
            streams.add("sym" + i + "@trade");
        }
        registry.subscribe("session-1", streams);

        String overflow =
                handler.handle(
                        "session-1",
                        "{\"method\":\"SUBSCRIBE\",\"params\":[\"overflow@trade\"],\"id\":50}");
        JsonNode node = objectMapper.readTree(overflow);
        assertThat(node.get("error").get("code").asInt()).isEqualTo(JsonRpcError.INVALID_PARAMS);
        assertThat(node.get("error").get("message").asText())
                .contains("Maximum subscription limit");
    }

    @Test
    @DisplayName("Should handle LIST_SUBSCRIPTIONS and return active streams")
    void shouldHandleListSubscriptions() throws Exception {
        registry.subscribe("session-1", java.util.List.of("btcusdt@trade", "ethusdt@kline_1m"));

        String listPayload = "{\"method\":\"LIST_SUBSCRIPTIONS\",\"id\":7}";
        String response = handler.handle("session-1", listPayload);

        JsonNode node = objectMapper.readTree(response);
        assertThat(node.get("id").asLong()).isEqualTo(7L);
        assertThat(node.get("result").isArray()).isTrue();
        assertThat(node.get("result").get(0).asText()).isEqualTo("btcusdt@trade");
        assertThat(node.get("result").get(1).asText()).isEqualTo("ethusdt@kline_1m");
    }

    @Test
    @DisplayName("Should handle UNSUBSCRIBE and remove streams")
    void shouldHandleUnsubscribe() throws Exception {
        registry.subscribe("session-1", java.util.List.of("btcusdt@trade", "btcusdt@ticker"));

        String unsubPayload =
                "{\"method\":\"UNSUBSCRIBE\",\"params\":[\"btcusdt@trade\"],\"id\":8}";
        String response = handler.handle("session-1", unsubPayload);

        JsonNode node = objectMapper.readTree(response);
        assertThat(node.get("result").isNull()).isTrue();
        assertThat(node.get("id").asLong()).isEqualTo(8L);
        assertThat(registry.getSubscriptions("session-1")).containsExactly("btcusdt@ticker");
    }

    @Test
    @DisplayName("Should return INVALID_PARAMS for invalid UNSUBSCRIBE params")
    void shouldReturnInvalidParamsForInvalidUnsubscribeParams() throws Exception {
        String invalidUnsub =
                handler.handle("session-1", "{\"method\":\"UNSUBSCRIBE\",\"params\":[],\"id\":9}");
        JsonNode node = objectMapper.readTree(invalidUnsub);
        assertThat(node.get("error").get("code").asInt()).isEqualTo(JsonRpcError.INVALID_PARAMS);

        String invalidPattern =
                handler.handle(
                        "session-1",
                        "{\"method\":\"UNSUBSCRIBE\",\"params\":[\"invalid\"],\"id\":10}");
        JsonNode patternNode = objectMapper.readTree(invalidPattern);
        assertThat(patternNode.get("error").get("code").asInt())
                .isEqualTo(JsonRpcError.INVALID_PARAMS);
    }
}
