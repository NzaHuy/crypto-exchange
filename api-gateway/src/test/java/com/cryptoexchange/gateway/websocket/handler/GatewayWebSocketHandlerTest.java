package com.cryptoexchange.gateway.websocket.handler;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.cryptoexchange.gateway.security.GatewayJwtValidator;
import com.cryptoexchange.gateway.websocket.auth.DefaultWebSocketTokenValidator;
import com.cryptoexchange.gateway.websocket.auth.WebSocketTokenValidator;
import com.cryptoexchange.gateway.websocket.config.GatewayWebSocketProperties;
import com.cryptoexchange.gateway.websocket.registry.DefaultWebSocketSubscriptionRegistry;
import com.cryptoexchange.gateway.websocket.registry.WebSocketSubscriptionRegistry;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.buffer.DefaultDataBufferFactory;
import org.springframework.web.reactive.socket.WebSocketMessage;
import org.springframework.web.reactive.socket.WebSocketSession;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

class GatewayWebSocketHandlerTest {

    private ObjectMapper objectMapper;
    private WebSocketSubscriptionRegistry registry;
    private WebSocketRateLimiter rateLimiter;
    private JsonRpcProtocolHandler protocolHandler;
    private GatewayWebSocketHandler handler;

    @BeforeEach
    void setUp() {
        objectMapper = new ObjectMapper();
        GatewayWebSocketProperties properties = GatewayWebSocketProperties.DEFAULT;
        registry =
                new DefaultWebSocketSubscriptionRegistry(
                        objectMapper, properties, Clock.systemUTC());
        WebSocketTokenValidator tokenValidator =
                new DefaultWebSocketTokenValidator(new GatewayJwtValidator(null));
        rateLimiter = new DefaultWebSocketRateLimiter(properties);
        protocolHandler =
                new JsonRpcProtocolHandler(
                        objectMapper, registry, tokenValidator, rateLimiter, properties);
        handler = new GatewayWebSocketHandler(protocolHandler, registry, rateLimiter);
    }

    @Test
    @DisplayName("Should handle incoming text messages and clean up on completion")
    void shouldHandleIncomingTextMessageAndCleanUp() {
        WebSocketSession session = mock(WebSocketSession.class);
        when(session.getId()).thenReturn("test-session-1");

        DefaultDataBufferFactory bufferFactory = new DefaultDataBufferFactory();
        WebSocketMessage pingMessage =
                new WebSocketMessage(
                        WebSocketMessage.Type.TEXT,
                        bufferFactory.wrap(
                                "{\"method\":\"PING\",\"id\":1}".getBytes(StandardCharsets.UTF_8)));

        when(session.receive()).thenReturn(Flux.just(pingMessage));
        when(session.textMessage(anyString()))
                .thenAnswer(
                        inv ->
                                new WebSocketMessage(
                                        WebSocketMessage.Type.TEXT,
                                        bufferFactory.wrap(
                                                ((String) inv.getArgument(0))
                                                        .getBytes(StandardCharsets.UTF_8))));
        when(session.send(any())).thenReturn(Mono.empty());

        handler.handle(session).block();

        // Registry should clean up session on termination
        assertThat(registry.isSessionRegistered("test-session-1")).isFalse();
        verify(session).send(any());
    }

    @Test
    @DisplayName("Should handle non-text binary frames without error")
    void shouldHandleNonTextFramesWithoutError() {
        WebSocketSession session = mock(WebSocketSession.class);
        when(session.getId()).thenReturn("test-session-binary");

        DefaultDataBufferFactory bufferFactory = new DefaultDataBufferFactory();
        WebSocketMessage binaryMessage =
                new WebSocketMessage(
                        WebSocketMessage.Type.BINARY,
                        bufferFactory.wrap(new byte[] {0x01, 0x02, 0x03}));

        when(session.receive()).thenReturn(Flux.just(binaryMessage));
        when(session.send(any())).thenReturn(Mono.empty());

        handler.handle(session).block();

        assertThat(registry.isSessionRegistered("test-session-binary")).isFalse();
    }

    @Test
    @DisplayName("Should clean up registry on session error")
    void shouldCleanUpRegistryOnSessionError() {
        WebSocketSession session = mock(WebSocketSession.class);
        when(session.getId()).thenReturn("test-session-error");

        DefaultDataBufferFactory bufferFactory = new DefaultDataBufferFactory();
        when(session.receive())
                .thenReturn(Flux.error(new RuntimeException("Simulated socket error")));
        when(session.textMessage(anyString()))
                .thenAnswer(
                        inv ->
                                new WebSocketMessage(
                                        WebSocketMessage.Type.TEXT,
                                        bufferFactory.wrap(
                                                ((String) inv.getArgument(0))
                                                        .getBytes(StandardCharsets.UTF_8))));
        when(session.send(any())).thenReturn(Mono.empty());

        try {
            handler.handle(session).block();
        } catch (Exception ignored) {
            // expected error signal
        }

        assertThat(registry.isSessionRegistered("test-session-error")).isFalse();
    }

    @Test
    @DisplayName("Should redact AUTH payloads in logs while preserving non-AUTH payloads")
    void shouldRedactAuthPayloadForLog() {
        String authPayload =
                "{\"method\":\"AUTH\",\"params\":[\"eyJhbGciOiJSUzI1NiJ9.secret.sig\"],\"id\":0}";
        String redacted = GatewayWebSocketHandler.redactPayloadForLog(authPayload);
        assertThat(redacted).isEqualTo("[REDACTED AUTH PAYLOAD]");
        assertThat(redacted).doesNotContain("eyJhbGciOiJSUzI1NiJ9");

        String unicodeEscapedAuth =
                "{\"method\":\"\\u0041UTH\",\"params\":[\"eyJhbGciOiJSUzI1NiJ9.secret.sig\"],\"id\":0}";
        assertThat(GatewayWebSocketHandler.redactPayloadForLog(unicodeEscapedAuth))
                .isEqualTo("[REDACTED AUTH PAYLOAD]");

        String pingPayload = "{\"method\":\"PING\",\"id\":1}";
        assertThat(GatewayWebSocketHandler.redactPayloadForLog(pingPayload)).isEqualTo(pingPayload);
        assertThat(GatewayWebSocketHandler.redactPayloadForLog(null)).isNull();
    }
}
