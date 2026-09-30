package com.cryptoexchange.gateway.websocket.model;

/** Outbound JSON-RPC 2.0 success response. */
public record JsonRpcSuccessResponse(Object result, Object id) implements JsonRpcResponse {}
