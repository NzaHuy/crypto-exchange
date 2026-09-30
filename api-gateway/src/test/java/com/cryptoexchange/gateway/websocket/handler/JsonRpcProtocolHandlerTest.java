package com.cryptoexchange.gateway.websocket.handler;

import static org.assertj.core.api.Assertions.assertThat;

import com.cryptoexchange.gateway.websocket.auth.DefaultWebSocketTokenValidator;
import com.cryptoexchange.gateway.websocket.auth.WebSocketTokenValidator;
import com.cryptoexchange.gateway.websocket.config.GatewayWebSocketProperties;
import com.cryptoexchange.gateway.websocket.model.JsonRpcError;
import com.cryptoexchange.gateway.websocket.registry.DefaultWebSocketSubscriptionRegistry;
import com.cryptoexchange.gateway.websocket.registry.WebSocketSubscriptionRegistry;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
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
        GatewayWebSocketProperties properties = new GatewayWebSocketProperties(50, 512);
        registry = new DefaultWebSocketSubscriptionRegistry(objectMapper, properties);
        WebSocketTokenValidator tokenValidator = new DefaultWebSocketTokenValidator(objectMapper);
        handler = new JsonRpcProtocolHandler(objectMapper, registry, tokenValidator);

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
        assertThat(node.get("id").asLong()).isEqualTo(4L);
        assertThat(node.has("error")).isFalse();
        assertThat(node.get("result").isNull()).isTrue();
        assertThat(registry.getSubscriptions("session-1"))
                .containsExactly("btcusdt@ticker", "btcusdt@trade");
    }

    @Test
    @DisplayName("Should return INVALID_PARAMS (-32602) when SUBSCRIBE params is not an array")
    void shouldReturnInvalidParamsWhenParamsNotArray() throws Exception {
        String subPayload = "{\"method\":\"SUBSCRIBE\",\"params\":\"not-array\",\"id\":5}";
        String response = handler.handle("session-1", subPayload);

        JsonNode node = objectMapper.readTree(response);
        assertThat(node.get("error").get("code").asInt()).isEqualTo(JsonRpcError.INVALID_PARAMS);
        assertThat(node.get("error").get("message").asText()).contains("must be a non-empty array");
        assertThat(node.get("id").asLong()).isEqualTo(5L);
    }

    @Test
    @DisplayName("Should return INVALID_PARAMS (-32602) when stream format does not match syntax")
    void shouldReturnInvalidParamsWhenStreamFormatInvalid() throws Exception {
        String subPayload = "{\"method\":\"SUBSCRIBE\",\"params\":[\"invalid-format\"],\"id\":6}";
        String response = handler.handle("session-1", subPayload);

        JsonNode node = objectMapper.readTree(response);
        assertThat(node.get("error").get("code").asInt()).isEqualTo(JsonRpcError.INVALID_PARAMS);
        assertThat(node.get("error").get("message").asText()).contains("Invalid stream format");
        assertThat(node.get("id").asLong()).isEqualTo(6L);
    }

    @Test
    @DisplayName("Should return INVALID_PARAMS (-32602) when max subscriptions limit is exceeded")
    void shouldReturnInvalidParamsWhenLimitExceeded() throws Exception {
        List<String> streams = new java.util.ArrayList<>();
        for (int i = 0; i < GatewayWebSocketProperties.DEFAULT_MAX_SUBSCRIPTIONS; i++) {
            streams.add("sym" + i + "@trade");
        }
        registry.subscribe("session-1", streams);

        String overflowPayload =
                "{\"method\":\"SUBSCRIBE\",\"params\":[\"overflow@trade\"],\"id\":99}";
        String response = handler.handle("session-1", overflowPayload);

        JsonNode node = objectMapper.readTree(response);
        assertThat(node.get("error").get("code").asInt()).isEqualTo(JsonRpcError.INVALID_PARAMS);
        assertThat(node.get("error").get("message").asText()).contains("limit exceeded");
    }

    @Test
    @DisplayName("Should handle LIST_SUBSCRIPTIONS and return active streams")
    void shouldHandleListSubscriptions() throws Exception {
        registry.subscribe("session-1", List.of("btcusdt@trade", "ethusdt@kline_1m"));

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
        registry.subscribe("session-1", List.of("btcusdt@trade", "btcusdt@ticker"));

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

    @Test
    @DisplayName(
            "Should return UNAUTHORIZED when subscribing to private stream without authentication")
    void shouldReturnUnauthorizedWhenSubscribingToPrivateStreamWithoutAuth() throws Exception {
        String subPayload = "{\"method\":\"SUBSCRIBE\",\"params\":[\"account@order\"],\"id\":30}";
        String response = handler.handle("session-1", subPayload);

        JsonNode node = objectMapper.readTree(response);
        assertThat(node.get("error").get("code").asInt()).isEqualTo(JsonRpcError.UNAUTHORIZED);
        assertThat(node.get("error").get("message").asText()).contains("Authentication required");
        assertThat(node.get("id").asLong()).isEqualTo(30L);
    }

    @Test
    @DisplayName("Should authenticate session with valid JWT token")
    void shouldAuthenticateSessionWithValidToken() throws Exception {
        String header =
                Base64.getUrlEncoder()
                        .withoutPadding()
                        .encodeToString(
                                "{\"alg\":\"RS256\",\"typ\":\"JWT\"}"
                                        .getBytes(StandardCharsets.UTF_8));
        long futureExp = Instant.now().getEpochSecond() + 3600;
        String payloadJson = "{\"sub\":\"user-42\",\"exp\":" + futureExp + "}";
        String payload =
                Base64.getUrlEncoder()
                        .withoutPadding()
                        .encodeToString(payloadJson.getBytes(StandardCharsets.UTF_8));
        String sampleJwt = header + "." + payload + ".dummy-signature";

        String authPayload = "{\"method\":\"AUTH\",\"params\":[\"" + sampleJwt + "\"],\"id\":31}";
        String response = handler.handle("session-1", authPayload);

        JsonNode node = objectMapper.readTree(response);
        assertThat(node.get("id").asLong()).isEqualTo(31L);
        assertThat(node.has("error")).isFalse();
        assertThat(node.get("result").get("authenticated").asBoolean()).isTrue();
        assertThat(node.get("result").get("userId").asText()).isEqualTo("user-42");
        assertThat(registry.isSessionAuthenticated("session-1")).isTrue();

        // Now subscribing to private stream should succeed
        String subPayload = "{\"method\":\"SUBSCRIBE\",\"params\":[\"account@order\"],\"id\":32}";
        String subResponse = handler.handle("session-1", subPayload);
        JsonNode subNode = objectMapper.readTree(subResponse);
        assertThat(subNode.has("error")).isFalse();
        assertThat(subNode.get("result").isNull()).isTrue();
        assertThat(registry.getSubscriptions("session-1")).contains("account@order");
    }

    @Test
    @DisplayName("Should return UNAUTHORIZED when AUTH token is expired or malformed")
    void shouldReturnUnauthorizedWhenAuthTokenIsInvalid() throws Exception {
        String invalidPayload = "{\"method\":\"AUTH\",\"params\":[\"invalid.token\"],\"id\":33}";
        String response = handler.handle("session-1", invalidPayload);

        JsonNode node = objectMapper.readTree(response);
        assertThat(node.get("error").get("code").asInt()).isEqualTo(JsonRpcError.UNAUTHORIZED);
        assertThat(node.get("id").asLong()).isEqualTo(33L);
    }
}
