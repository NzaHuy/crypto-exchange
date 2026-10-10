package com.cryptoexchange.gateway.websocket.model;

/** Outbound JSON-RPC 2.0 error response. */
public record JsonRpcErrorResponse(String jsonrpc, JsonRpcError error, Object id)
        implements JsonRpcResponse {
    public JsonRpcErrorResponse(JsonRpcError error, Object id) {
        this("2.0", error, id);
    }
}
