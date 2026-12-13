package com.cryptoexchange.gateway.filter;

import static org.assertj.core.api.Assertions.assertThat;

import com.cryptoexchange.gateway.error.ErrorResponseRenderer;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.core.Ordered;
import org.springframework.http.HttpStatus;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Mono;

class WebSocketQueryParamFilterTest {

    private ObjectMapper objectMapper;
    private WebSocketQueryParamFilter filter;

    @BeforeEach
    void setUp() {
        objectMapper = new ObjectMapper();
        ErrorResponseRenderer renderer = new ErrorResponseRenderer(objectMapper);
        filter = new WebSocketQueryParamFilter(renderer);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "token",
                "TOKEN",
                "access_token",
                "ACCESS_TOKEN",
                "jwt",
                "Jwt",
                "auth",
                "authorization",
                "Authorization"
            })
    @DisplayName(
            "Should reject /ws handshake with HTTP 400 when credential query param is present"
                    + " without echoing secret")
    void shouldRejectWsHandshakeWithCredentialQueryParam(String paramName) throws Exception {
        String secretToken = "eyJhbGciOiJSUzI1NiJ9.super-secret-payload.signature";
        MockServerHttpRequest request =
                MockServerHttpRequest.get("/ws?" + paramName + "=" + secretToken).build();
        MockServerWebExchange exchange = MockServerWebExchange.from(request);
        AtomicBoolean chainCalled = new AtomicBoolean(false);
        WebFilterChain chain =
                ex -> {
                    chainCalled.set(true);
                    return Mono.empty();
                };

        filter.filter(exchange, chain).block();

        assertThat(chainCalled).isFalse();
        assertThat(exchange.getResponse().getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);

        String body = exchange.getResponse().getBodyAsString().block();
        assertThat(body).isNotNull();
        assertThat(body).doesNotContain(secretToken);

        JsonNode json = objectMapper.readTree(body);
        assertThat(json.get("status").asInt()).isEqualTo(400);
        assertThat(json.get("code").asText()).isEqualTo("INVALID_INPUT");
        assertThat(json.get("message").asText()).contains("AUTH");
    }

    @Test
    @DisplayName("Should reject path-traversal variant /api/../ws?token=... with HTTP 400")
    void shouldRejectCanonicalizedWsPathWithTokenParam() {
        MockServerHttpRequest request =
                MockServerHttpRequest.get("/api/../ws?token=secret-value").build();
        MockServerWebExchange exchange = MockServerWebExchange.from(request);
        AtomicBoolean chainCalled = new AtomicBoolean(false);

        filter.filter(
                        exchange,
                        ex -> {
                            chainCalled.set(true);
                            return Mono.empty();
                        })
                .block();

        assertThat(chainCalled).isFalse();
        assertThat(exchange.getResponse().getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
    }

    @Test
    @DisplayName("Should allow /ws handshake without credential query params")
    void shouldAllowWsHandshakeWithoutCredentialQueryParams() {
        MockServerHttpRequest cleanRequest = MockServerHttpRequest.get("/ws").build();
        MockServerWebExchange cleanExchange = MockServerWebExchange.from(cleanRequest);
        AtomicBoolean cleanChainCalled = new AtomicBoolean(false);

        filter.filter(
                        cleanExchange,
                        ex -> {
                            cleanChainCalled.set(true);
                            return Mono.empty();
                        })
                .block();
        assertThat(cleanChainCalled).isTrue();

        MockServerHttpRequest benignQueryRequest = MockServerHttpRequest.get("/ws?v=1").build();
        MockServerWebExchange benignExchange = MockServerWebExchange.from(benignQueryRequest);
        AtomicBoolean benignChainCalled = new AtomicBoolean(false);

        filter.filter(
                        benignExchange,
                        ex -> {
                            benignChainCalled.set(true);
                            return Mono.empty();
                        })
                .block();
        assertThat(benignChainCalled).isTrue();
    }

    @Test
    @DisplayName("Should not interfere with non-WebSocket paths")
    void shouldIgnoreNonWebSocketPaths() {
        MockServerHttpRequest request =
                MockServerHttpRequest.get("/api/v1/market/trades?token=abc").build();
        MockServerWebExchange exchange = MockServerWebExchange.from(request);
        AtomicBoolean chainCalled = new AtomicBoolean(false);

        filter.filter(
                        exchange,
                        ex -> {
                            chainCalled.set(true);
                            return Mono.empty();
                        })
                .block();

        assertThat(chainCalled).isTrue();
        assertThat(exchange.getResponse().getStatusCode()).isNull();
    }

    @Test
    @DisplayName("Should run after JwtGatekeeperFilter in the perimeter filter chain")
    void shouldHaveExpectedFilterOrder() {
        assertThat(filter.getOrder()).isEqualTo(Ordered.HIGHEST_PRECEDENCE + 4);
    }
}
