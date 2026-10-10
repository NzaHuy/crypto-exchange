package com.cryptoexchange.gateway.websocket.model;

/** Sealed interface for outbound JSON-RPC 2.0 responses. */
public sealed interface JsonRpcResponse permits JsonRpcSuccessResponse, JsonRpcErrorResponse {

    String jsonrpc();

    Object id();

    static JsonRpcResponse success(Object id, Object result) {
        return new JsonRpcSuccessResponse(result, id);
    }

    static JsonRpcResponse error(Object id, JsonRpcError error) {
        return new JsonRpcErrorResponse(error, id);
    }
}
