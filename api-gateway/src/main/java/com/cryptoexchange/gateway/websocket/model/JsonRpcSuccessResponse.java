package com.cryptoexchange.gateway.websocket.model;

/** Outbound JSON-RPC 2.0 success response. */
public record JsonRpcSuccessResponse(String jsonrpc, Object result, Object id)
        implements JsonRpcResponse {
    public JsonRpcSuccessResponse(Object result, Object id) {
        this("2.0", result, id);
    }
}
