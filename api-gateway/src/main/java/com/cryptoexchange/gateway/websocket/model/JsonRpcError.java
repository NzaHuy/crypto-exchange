package com.cryptoexchange.gateway.websocket.model;

/** Standard JSON-RPC 2.0 error representation. */
public record JsonRpcError(int code, String message) {
    public static final int PARSE_ERROR = -32700;
    public static final int INVALID_REQUEST = -32600;
    public static final int METHOD_NOT_FOUND = -32601;
    public static final int INVALID_PARAMS = -32602;
    public static final int INTERNAL_ERROR = -32603;
    public static final int RATE_LIMIT_EXCEEDED = -32000;
    public static final int UNAUTHORIZED = -32001;
    public static final int TOKEN_EXPIRED = -32002;

    public static JsonRpcError parseError(String message) {
        return new JsonRpcError(PARSE_ERROR, message);
    }

    public static JsonRpcError invalidRequest(String message) {
        return new JsonRpcError(INVALID_REQUEST, message);
    }

    public static JsonRpcError methodNotFound(String message) {
        return new JsonRpcError(METHOD_NOT_FOUND, message);
    }

    public static JsonRpcError invalidParams(String message) {
        return new JsonRpcError(INVALID_PARAMS, message);
    }

    public static JsonRpcError internalError(String message) {
        return new JsonRpcError(INTERNAL_ERROR, message);
    }

    public static JsonRpcError rateLimitExceeded(String message) {
        return new JsonRpcError(RATE_LIMIT_EXCEEDED, message);
    }

    public static JsonRpcError unauthorized(String message) {
        return new JsonRpcError(UNAUTHORIZED, message);
    }

    public static JsonRpcError tokenExpired(String message) {
        return new JsonRpcError(TOKEN_EXPIRED, message);
    }
}
