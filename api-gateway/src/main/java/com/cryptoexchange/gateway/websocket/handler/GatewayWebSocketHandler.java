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
 * streaming, and resource cleanup.
 */
@Component
public class GatewayWebSocketHandler implements WebSocketHandler {

    private static final Logger log = LoggerFactory.getLogger(GatewayWebSocketHandler.class);
    private static final int BUFFER_CAPACITY = 512;

    private final JsonRpcProtocolHandler jsonRpcProtocolHandler;
    private final WebSocketSubscriptionRegistry subscriptionRegistry;

    public GatewayWebSocketHandler(
            JsonRpcProtocolHandler jsonRpcProtocolHandler,
            WebSocketSubscriptionRegistry subscriptionRegistry) {
        this.jsonRpcProtocolHandler = jsonRpcProtocolHandler;
        this.subscriptionRegistry = subscriptionRegistry;
    }

    @Override
    public Mono<Void> handle(WebSocketSession session) {
        String sessionId = session.getId();
        log.info("WebSocket connection established: session {}", sessionId);

        Sinks.Many<String> outboundSink =
                Sinks.many().multicast().onBackpressureBuffer(BUFFER_CAPACITY, false);
        subscriptionRegistry.registerSession(sessionId, outboundSink);

        Mono<Void> inbound =
                session.receive()
                        .doOnNext(
                                message -> {
                                    if (message.getType() == WebSocketMessage.Type.TEXT) {
                                        String payload = message.getPayloadAsText();
                                        log.debug(
                                                "Received message from session {}: {}",
                                                sessionId,
                                                payload);
                                        String response =
                                                jsonRpcProtocolHandler.handle(sessionId, payload);
                                        if (response != null) {
                                            outboundSink.tryEmitNext(response);
                                        }
                                    }
                                })
                        .doOnError(
                                error ->
                                        log.debug(
                                                "WebSocket error on session {}: {}",
                                                sessionId,
                                                error.getMessage()))
                        .then();

        Mono<Void> outbound = session.send(outboundSink.asFlux().map(session::textMessage));

        return Mono.when(inbound, outbound)
                .doFinally(
                        signalType -> {
                            log.info(
                                    "WebSocket session {} terminated (signal: {})",
                                    sessionId,
                                    signalType);
                            subscriptionRegistry.unregisterSession(sessionId);
                        });
    }
}
