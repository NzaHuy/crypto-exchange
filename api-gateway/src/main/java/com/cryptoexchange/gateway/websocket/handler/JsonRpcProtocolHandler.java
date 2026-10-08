package com.cryptoexchange.gateway.websocket.handler;

import com.cryptoexchange.gateway.websocket.auth.WebSocketTokenValidator;
import com.cryptoexchange.gateway.websocket.model.JsonRpcError;
import com.cryptoexchange.gateway.websocket.model.JsonRpcResponse;
import com.cryptoexchange.gateway.websocket.registry.WebSocketSubscriptionRegistry;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Parses and processes JSON-RPC 2.0 control protocol messages for WebSocket sessions. Supports
 * SUBSCRIBE, UNSUBSCRIBE, LIST_SUBSCRIPTIONS, PING/PONG keepalive, and AUTH methods.
 */
@Component
public class JsonRpcProtocolHandler {

    private static final Logger log = LoggerFactory.getLogger(JsonRpcProtocolHandler.class);
    private static final String PARAMS_ARRAY_ERROR =
            "Params must be an array of stream names, e.g. [\"btcusdt@trade\"]";

    public static final String METHOD_SUBSCRIBE = "SUBSCRIBE";
    public static final String METHOD_UNSUBSCRIBE = "UNSUBSCRIBE";
    public static final String METHOD_LIST_SUBSCRIPTIONS = "LIST_SUBSCRIPTIONS";
    public static final String METHOD_PING = "PING";
    public static final String METHOD_PONG = "PONG";
    public static final String METHOD_AUTH = "AUTH";

    private final ObjectMapper objectMapper;
    private final WebSocketSubscriptionRegistry subscriptionRegistry;
    private final WebSocketTokenValidator tokenValidator;
    private final WebSocketRateLimiter rateLimiter;

    public JsonRpcProtocolHandler(
            ObjectMapper objectMapper,
            WebSocketSubscriptionRegistry subscriptionRegistry,
            WebSocketTokenValidator tokenValidator,
            WebSocketRateLimiter rateLimiter) {
        this.objectMapper = objectMapper.copy();
        this.subscriptionRegistry = subscriptionRegistry;
        this.tokenValidator = tokenValidator;
        this.rateLimiter = rateLimiter;
    }

    /**
     * Parses and processes an incoming JSON-RPC message, returning the serialized JSON response or
     * null if the message is a notification or keepalive PONG requiring no response.
     */
    public String handle(String sessionId, String textPayload) {
        // Enforce rate limiting before JSON parsing to protect gateway from parser DoS
        if (!rateLimiter.tryAcquire(sessionId)) {
            log.warn("Rate limit exceeded for session {}", sessionId);
            return serialize(
                    JsonRpcResponse.error(
                            null,
                            JsonRpcError.rateLimitExceeded(
                                    "Rate limit exceeded: maximum 5 control messages per"
                                            + " second")));
        }

        JsonNode rootNode;
        try {
            rootNode = objectMapper.readTree(textPayload);
        } catch (JsonProcessingException e) {
            log.debug(
                    "Failed to parse JSON-RPC payload from session {}: {}",
                    sessionId,
                    e.getMessage());
            return serialize(
                    JsonRpcResponse.error(null, JsonRpcError.parseError("Invalid JSON payload")));
        }

        if (rootNode == null || !rootNode.isObject()) {
            return serialize(
                    JsonRpcResponse.error(
                            null, JsonRpcError.invalidRequest("Payload must be a JSON object")));
        }

        boolean isNotification = !rootNode.has("id");
        Object id = extractId(rootNode);

        if (!rootNode.has("method") || !rootNode.get("method").isTextual()) {
            if (isNotification) {
                return null;
            }
            return serialize(
                    JsonRpcResponse.error(
                            id, JsonRpcError.invalidRequest("Missing or invalid 'method' field")));
        }

        String method = rootNode.get("method").asText();

        // PONG is a keepalive heartbeat acknowledgment from client; server logs and does not reply
        if (METHOD_PONG.equals(method)) {
            log.debug("Received keepalive PONG from session {}", sessionId);
            return null;
        }

        JsonRpcResponse response =
                switch (method) {
                    case METHOD_SUBSCRIBE -> handleSubscribe(sessionId, rootNode, id);
                    case METHOD_UNSUBSCRIBE -> handleUnsubscribe(sessionId, rootNode, id);
                    case METHOD_LIST_SUBSCRIPTIONS -> handleListSubscriptions(sessionId, id);
                    case METHOD_PING -> handlePing(id);
                    case METHOD_AUTH -> handleAuth(sessionId, rootNode, id);
                    default ->
                            JsonRpcResponse.error(
                                    id,
                                    JsonRpcError.methodNotFound("Method not supported: " + method));
                };

        // Per JSON-RPC 2.0 specification section 4.1, the server MUST NOT reply to a Notification
        if (isNotification) {
            return null;
        }

        return serialize(response);
    }

    private JsonRpcResponse handleSubscribe(String sessionId, JsonNode rootNode, Object id) {
        StreamExtractionResult result = extractAndValidateStreams(rootNode, id);
        if (result.errorResponse() != null) {
            return result.errorResponse();
        }

        for (String stream : result.streams()) {
            if (subscriptionRegistry.isPrivateStream(stream)
                    && !subscriptionRegistry.isSessionAuthenticated(sessionId)) {
                return JsonRpcResponse.error(
                        id,
                        JsonRpcError.unauthorized(
                                "Authentication required to subscribe to private stream: "
                                        + stream));
            }
        }

        boolean success = subscriptionRegistry.subscribe(sessionId, result.streams());
        if (!success) {
            return JsonRpcResponse.error(
                    id,
                    JsonRpcError.invalidParams(
                            "Failed to subscribe: limit exceeded or invalid stream format"));
        }

        return JsonRpcResponse.success(id, null);
    }

    private JsonRpcResponse handleUnsubscribe(String sessionId, JsonNode rootNode, Object id) {
        StreamExtractionResult result = extractAndValidateStreams(rootNode, id);
        if (result.errorResponse() != null) {
            return result.errorResponse();
        }

        subscriptionRegistry.unsubscribe(sessionId, result.streams());
        return JsonRpcResponse.success(id, null);
    }

    private JsonRpcResponse handleListSubscriptions(String sessionId, Object id) {
        List<String> subscriptions = subscriptionRegistry.getSubscriptions(sessionId);
        return JsonRpcResponse.success(id, subscriptions);
    }

    private JsonRpcResponse handlePing(Object id) {
        return JsonRpcResponse.success(id, "PONG");
    }

    private JsonRpcResponse handleAuth(String sessionId, JsonNode rootNode, Object id) {
        if (!rootNode.has("params") || !rootNode.get("params").isArray()) {
            return JsonRpcResponse.error(
                    id,
                    JsonRpcError.invalidParams("Params must be an array containing a JWT token"));
        }
        JsonNode paramsArray = rootNode.get("params");
        if (paramsArray.isEmpty()
                || !paramsArray.get(0).isTextual()
                || paramsArray.get(0).asText().isBlank()) {
            return JsonRpcResponse.error(
                    id,
                    JsonRpcError.invalidParams("Params must be an array containing a JWT token"));
        }

        String token = paramsArray.get(0).asText();
        Optional<String> maybeUserId = tokenValidator.validateAndExtractUserId(token);
        if (maybeUserId.isEmpty()) {
            log.warn("WebSocket AUTH failed for session {}: invalid or expired token", sessionId);
            return JsonRpcResponse.error(
                    id,
                    JsonRpcError.unauthorized("Authentication failed: invalid or expired token"));
        }

        String userId = maybeUserId.get();
        subscriptionRegistry.authenticateSession(sessionId, userId);
        log.info("WebSocket session {} authenticated as user {}", sessionId, userId);
        return JsonRpcResponse.success(
                id, java.util.Map.of("authenticated", true, "userId", userId));
    }

    private Object extractId(JsonNode rootNode) {
        if (rootNode.has("id")) {
            JsonNode idNode = rootNode.get("id");
            if (idNode.isNumber()) {
                return idNode.numberValue();
            } else if (idNode.isTextual()) {
                return idNode.asText();
            }
        }
        return null;
    }

    private record StreamExtractionResult(List<String> streams, JsonRpcResponse errorResponse) {}

    private StreamExtractionResult extractAndValidateStreams(JsonNode rootNode, Object id) {
        if (!rootNode.has("params") || !rootNode.get("params").isArray()) {
            return new StreamExtractionResult(
                    null,
                    JsonRpcResponse.error(id, JsonRpcError.invalidParams(PARAMS_ARRAY_ERROR)));
        }

        JsonNode paramsArray = rootNode.get("params");
        if (paramsArray.isEmpty()) {
            return new StreamExtractionResult(
                    null,
                    JsonRpcResponse.error(id, JsonRpcError.invalidParams(PARAMS_ARRAY_ERROR)));
        }

        List<String> streams = new ArrayList<>();
        for (JsonNode item : paramsArray) {
            if (!item.isTextual() || item.asText().isBlank()) {
                return new StreamExtractionResult(
                        null,
                        JsonRpcResponse.error(id, JsonRpcError.invalidParams(PARAMS_ARRAY_ERROR)));
            }
            String stream = item.asText().trim().toLowerCase();
            if (!subscriptionRegistry.isValidStream(stream)) {
                return new StreamExtractionResult(
                        null,
                        JsonRpcResponse.error(
                                id,
                                JsonRpcError.invalidParams(
                                        "Invalid stream format: '"
                                                + stream
                                                + "'. Expected format: {symbol}@{streamType}")));
            }
            streams.add(stream);
        }
        return new StreamExtractionResult(streams, null);
    }

    private String serialize(JsonRpcResponse response) {
        try {
            return objectMapper.writeValueAsString(response);
        } catch (JsonProcessingException e) {
            log.error("Failed to serialize JSON-RPC response", e);
            return "{\"jsonrpc\":\"2.0\",\"error\":{\"code\":-32603,\"message\":\"Internal"
                    + " error\"},\"id\":null}";
        }
    }
}
