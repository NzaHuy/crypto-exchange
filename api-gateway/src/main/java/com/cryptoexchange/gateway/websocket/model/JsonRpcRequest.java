package com.cryptoexchange.gateway.websocket.model;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import java.util.List;

/** Inbound JSON-RPC 2.0 control request from WebSocket clients. */
@JsonIgnoreProperties(ignoreUnknown = true)
public record JsonRpcRequest(String method, List<String> params, Object id) {
    public JsonRpcRequest {
        params = params == null ? List.of() : List.copyOf(params);
    }
}
