package com.cryptoexchange.gateway.websocket.model;

/**
 * Outbound WebSocket stream payload wrapper matching Binance format: {"stream": "...", "data":
 * ...}.
 */
public record StreamDataMessage<T>(String stream, T data) {}
