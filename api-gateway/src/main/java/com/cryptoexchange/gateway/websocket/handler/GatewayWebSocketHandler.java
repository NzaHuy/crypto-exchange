package com.cryptoexchange.gateway.websocket.handler;

import com.cryptoexchange.gateway.websocket.registry.WebSocketSubscriptionRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.socket.WebSocketHandler;
import org.springframework.web.reactive.socket.WebSocketMessage;
import org.springframework.web.reactive.socket.WebSocketSession;
import reactor.core.publisher.Mono;
import reactor.core.publisher.Sinks;

/**
 * Spring WebFlux WebSocketHandler managing client session lifecycles, bidirectional message
 * streaming, thread-safe backpressure emission, and resource cleanup.
 */
@Component
public class GatewayWebSocketHandler implements WebSocketHandler {

    private static final Logger log = LoggerFactory.getLogger(GatewayWebSocketHandler.class);
    private static final String REDACTED_AUTH_LOG = "[REDACTED AUTH PAYLOAD]";

    private final JsonRpcProtocolHandler jsonRpcProtocolHandler;
    private final WebSocketSubscriptionRegistry subscriptionRegistry;
    private final WebSocketRateLimiter rateLimiter;

    public GatewayWebSocketHandler(
            JsonRpcProtocolHandler jsonRpcProtocolHandler,
            WebSocketSubscriptionRegistry subscriptionRegistry,
            WebSocketRateLimiter rateLimiter) {
        this.jsonRpcProtocolHandler = jsonRpcProtocolHandler;
        this.subscriptionRegistry = subscriptionRegistry;
        this.rateLimiter = rateLimiter;
    }

    @Override
    public Mono<Void> handle(WebSocketSession session) {
        String sessionId = session.getId();
        log.info("WebSocket connection established: session {}", sessionId);

        Sinks.Many<String> outboundSink = subscriptionRegistry.registerSession(sessionId);

        Mono<Void> inbound =
                session.receive()
                        .doOnNext(
                                message -> {
                                    try {
                                        if (message.getType() == WebSocketMessage.Type.TEXT) {
                                            String payload = message.getPayloadAsText();
                                            if (log.isDebugEnabled()) {
                                                log.debug(
                                                        "Received message from session {}: {}",
                                                        sessionId,
                                                        redactPayloadForLog(payload));
                                            }
                                            String response =
                                                    jsonRpcProtocolHandler.handle(
                                                            sessionId, payload);
                                            if (response != null) {
                                                subscriptionRegistry.sendToSession(
                                                        sessionId, response);
                                            }
                                        }
                                    } catch (Exception e) {
                                        log.warn(
                                                "Error handling inbound WebSocket message on"
                                                        + " session {}: {}",
                                                sessionId,
                                                e.getMessage());
                                    }
                                })
                        .doOnError(
                                error ->
                                        log.debug(
                                                "WebSocket error on session {}: {}",
                                                sessionId,
                                                error.getMessage()))
                        .doFinally(
                                signalType -> {
                                    synchronized (outboundSink) {
                                        outboundSink.tryEmitComplete();
                                    }
                                })
                        .then();

        Mono<Void> outbound = session.send(outboundSink.asFlux().map(session::textMessage));

        return Mono.when(inbound, outbound)
                .doFinally(
                        signalType -> {
                            log.info(
                                    "WebSocket session {} terminated (signal: {})",
                                    sessionId,
                                    signalType);
                            rateLimiter.releaseSession(sessionId);
                            subscriptionRegistry.unregisterSession(sessionId);
                        });
    }

    static String redactPayloadForLog(String payload) {
        if (payload != null
                && (payload.contains("\"AUTH\"")
                        || payload.contains("\\u")
                        || payload.contains("\\U"))) {
            return REDACTED_AUTH_LOG;
        }
        return payload;
    }
}
