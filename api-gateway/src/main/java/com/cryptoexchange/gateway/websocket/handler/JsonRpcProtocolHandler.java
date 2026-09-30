package com.cryptoexchange.gateway.websocket.handler;

import com.cryptoexchange.gateway.websocket.model.JsonRpcError;
import com.cryptoexchange.gateway.websocket.model.JsonRpcResponse;
import com.cryptoexchange.gateway.websocket.registry.WebSocketSubscriptionRegistry;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Handles incoming JSON-RPC 2.0 control messages over WebSocket connections. Dispatches SUBSCRIBE,
 * UNSUBSCRIBE, LIST_SUBSCRIPTIONS, and PING commands.
 */
@Component
public class JsonRpcProtocolHandler {

    private static final Logger log = LoggerFactory.getLogger(JsonRpcProtocolHandler.class);

    private static final Pattern STREAM_NAME_PATTERN =
            Pattern.compile("^[a-z0-9_]+(@[a-z0-9_]+)+$");

    public static final String METHOD_SUBSCRIBE = "SUBSCRIBE";
    public static final String METHOD_UNSUBSCRIBE = "UNSUBSCRIBE";
    public static final String METHOD_LIST_SUBSCRIPTIONS = "LIST_SUBSCRIPTIONS";
    public static final String METHOD_PING = "PING";

    private final ObjectMapper objectMapper;
    private final WebSocketSubscriptionRegistry subscriptionRegistry;

    public JsonRpcProtocolHandler(
            ObjectMapper objectMapper, WebSocketSubscriptionRegistry subscriptionRegistry) {
        this.objectMapper = objectMapper.copy();
        this.subscriptionRegistry = subscriptionRegistry;
    }

    /**
     * Parses and processes an incoming JSON-RPC message, returning the serialized JSON response.
     */
    public String handle(String sessionId, String textPayload) {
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

        Object id = extractId(rootNode);

        if (!rootNode.has("method") || !rootNode.get("method").isTextual()) {
            return serialize(
                    JsonRpcResponse.error(
                            id, JsonRpcError.invalidRequest("Missing or invalid 'method' field")));
        }

        String method = rootNode.get("method").asText();

        JsonRpcResponse response =
                switch (method) {
                    case METHOD_SUBSCRIBE -> handleSubscribe(sessionId, rootNode, id);
                    case METHOD_UNSUBSCRIBE -> handleUnsubscribe(sessionId, rootNode, id);
                    case METHOD_LIST_SUBSCRIPTIONS -> handleListSubscriptions(sessionId, id);
                    case METHOD_PING -> handlePing(id);
                    default ->
                            JsonRpcResponse.error(
                                    id,
                                    JsonRpcError.methodNotFound("Method not supported: " + method));
                };

        return serialize(response);
    }

    private JsonRpcResponse handleSubscribe(String sessionId, JsonNode rootNode, Object id) {
        StreamExtractionResult result = extractAndValidateStreams(rootNode, id);
        if (result.errorResponse() != null) {
            return result.errorResponse();
        }

        boolean success = subscriptionRegistry.subscribe(sessionId, result.streams());
        if (!success) {
            return JsonRpcResponse.error(
                    id,
                    JsonRpcError.invalidParams(
                            "Maximum subscription limit of "
                                    + WebSocketSubscriptionRegistry.MAX_SUBSCRIPTIONS_PER_CONNECTION
                                    + " exceeded"));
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

    private static Object extractId(JsonNode rootNode) {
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
                    JsonRpcResponse.error(
                            id,
                            JsonRpcError.invalidParams(
                                    "Params must be a non-empty array of stream names")));
        }

        JsonNode paramsArray = rootNode.get("params");
        if (paramsArray.isEmpty()) {
            return new StreamExtractionResult(
                    null,
                    JsonRpcResponse.error(
                            id,
                            JsonRpcError.invalidParams(
                                    "Params must be a non-empty array of stream names")));
        }

        List<String> streams = new ArrayList<>();
        for (JsonNode item : paramsArray) {
            if (!item.isTextual() || item.asText().isBlank()) {
                return new StreamExtractionResult(
                        null,
                        JsonRpcResponse.error(
                                id,
                                JsonRpcError.invalidParams(
                                        "Params must be a non-empty array of stream names")));
            }
            String stream = item.asText().trim().toLowerCase();
            if (!STREAM_NAME_PATTERN.matcher(stream).matches()) {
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
            return "{\"error\":{\"code\":-32603,\"message\":\"Internal error\"},\"id\":null}";
        }
    }
}
