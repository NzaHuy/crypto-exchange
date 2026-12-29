package com.cryptoexchange.gateway.error;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.cryptoexchange.common.response.ApiErrorResponse;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.ConnectException;
import java.util.concurrent.TimeoutException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.web.server.ResponseStatusException;

class GlobalErrorWebExceptionHandlerTest {

    private GlobalErrorWebExceptionHandler handler;
    private ObjectMapper objectMapper;

    @BeforeEach
    void setUp() {
        objectMapper = new ObjectMapper();
        ErrorResponseRenderer renderer = new ErrorResponseRenderer(objectMapper);
        handler = new GlobalErrorWebExceptionHandler(renderer);
    }

    @Test
    @DisplayName("Should handle 404 ResponseStatusException as RESOURCE_NOT_FOUND")
    void shouldHandle404() throws Exception {
        MockServerWebExchange exchange =
                MockServerWebExchange.from(MockServerHttpRequest.get("/api/v1/unknown").build());
        ResponseStatusException ex =
                new ResponseStatusException(HttpStatus.NOT_FOUND, "Route not found");

        handler.handle(exchange, ex).block();

        assertThat(exchange.getResponse().getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        String body = exchange.getResponse().getBodyAsString().block();
        ApiErrorResponse error = objectMapper.readValue(body, ApiErrorResponse.class);
        assertThat(error.status()).isEqualTo(404);
        assertThat(error.code()).isEqualTo("RESOURCE_NOT_FOUND");
    }

    @Test
    @DisplayName("Should handle ConnectException as 503 SERVICE_UNAVAILABLE")
    void shouldHandleConnectException() throws Exception {
        MockServerWebExchange exchange =
                MockServerWebExchange.from(
                        MockServerHttpRequest.get("/api/v1/trading/orders").build());
        ConnectException ex = new ConnectException("Connection refused");

        handler.handle(exchange, ex).block();

        assertThat(exchange.getResponse().getStatusCode())
                .isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        String body = exchange.getResponse().getBodyAsString().block();
        ApiErrorResponse error = objectMapper.readValue(body, ApiErrorResponse.class);
        assertThat(error.status()).isEqualTo(503);
        assertThat(error.code()).isEqualTo("SERVICE_UNAVAILABLE");
    }

    @Test
    @DisplayName("Should handle TimeoutException as 504 Gateway Timeout")
    void shouldHandleTimeoutException() throws Exception {
        MockServerWebExchange exchange =
                MockServerWebExchange.from(
                        MockServerHttpRequest.get("/api/v1/wallet/balances").build());
        TimeoutException ex = new TimeoutException("Request timed out");

        handler.handle(exchange, ex).block();

        assertThat(exchange.getResponse().getStatusCode()).isEqualTo(HttpStatus.GATEWAY_TIMEOUT);
        String body = exchange.getResponse().getBodyAsString().block();
        ApiErrorResponse error = objectMapper.readValue(body, ApiErrorResponse.class);
        assertThat(error.status()).isEqualTo(504);
        assertThat(error.code()).isEqualTo("SERVICE_UNAVAILABLE");
    }

    @Test
    @DisplayName("Should handle generic RuntimeException as 500 INTERNAL_SERVER_ERROR")
    void shouldHandleGenericException() throws Exception {
        MockServerWebExchange exchange =
                MockServerWebExchange.from(
                        MockServerHttpRequest.get("/api/v1/market/ticker").build());
        RuntimeException ex = new RuntimeException("Unexpected runtime error");

        handler.handle(exchange, ex).block();

        assertThat(exchange.getResponse().getStatusCode())
                .isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR);
        String body = exchange.getResponse().getBodyAsString().block();
        ApiErrorResponse error = objectMapper.readValue(body, ApiErrorResponse.class);
        assertThat(error.status()).isEqualTo(500);
        assertThat(error.code()).isEqualTo("INTERNAL_SERVER_ERROR");
    }

    @Test
    @DisplayName("Should handle deeply-nested ConnectException as 503 SERVICE_UNAVAILABLE")
    void shouldHandleDeeplyNestedConnectException() throws Exception {
        MockServerWebExchange exchange =
                MockServerWebExchange.from(
                        MockServerHttpRequest.get("/api/v1/trading/orders").build());
        Exception ex =
                new RuntimeException(
                        "Wrapper level 1",
                        new IllegalStateException(
                                "Wrapper level 2", new ConnectException("Connection refused")));

        handler.handle(exchange, ex).block();

        assertThat(exchange.getResponse().getStatusCode())
                .isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        String body = exchange.getResponse().getBodyAsString().block();
        ApiErrorResponse error = objectMapper.readValue(body, ApiErrorResponse.class);
        assertThat(error.status()).isEqualTo(503);
        assertThat(error.code()).isEqualTo("SERVICE_UNAVAILABLE");
    }

    @Test
    @DisplayName("Should sanitize 5xx ResponseStatusException reason to default message")
    void shouldSanitize5xxResponseStatusExceptionMessage() throws Exception {
        MockServerWebExchange exchange =
                MockServerWebExchange.from(
                        MockServerHttpRequest.get("/api/v1/trading/orders").build());
        ResponseStatusException ex =
                new ResponseStatusException(
                        HttpStatus.INTERNAL_SERVER_ERROR,
                        "Sensitive database connection leaked info");

        handler.handle(exchange, ex).block();

        assertThat(exchange.getResponse().getStatusCode())
                .isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR);
        String body = exchange.getResponse().getBodyAsString().block();
        ApiErrorResponse error = objectMapper.readValue(body, ApiErrorResponse.class);
        assertThat(error.message()).doesNotContain("Sensitive database connection leaked info");
        assertThat(error.message()).isEqualTo("An internal server error occurred");
    }

    @Test
    @DisplayName("Should handle 405 MethodNotAllowed ResponseStatusException")
    void shouldHandle405MethodNotAllowed() throws Exception {
        MockServerWebExchange exchange =
                MockServerWebExchange.from(
                        MockServerHttpRequest.post("/api/v1/market/ticker").build());
        ResponseStatusException ex =
                new ResponseStatusException(HttpStatus.METHOD_NOT_ALLOWED, "Method Not Allowed");

        handler.handle(exchange, ex).block();

        assertThat(exchange.getResponse().getStatusCode()).isEqualTo(HttpStatus.METHOD_NOT_ALLOWED);
        String body = exchange.getResponse().getBodyAsString().block();
        ApiErrorResponse error = objectMapper.readValue(body, ApiErrorResponse.class);
        assertThat(error.status()).isEqualTo(405);
        assertThat(error.code()).isEqualTo("METHOD_NOT_ALLOWED");
    }

    @Test
    @DisplayName("Should handle 401 Unauthorized ResponseStatusException")
    void shouldHandle401Unauthorized() throws Exception {
        MockServerWebExchange exchange =
                MockServerWebExchange.from(
                        MockServerHttpRequest.get("/api/v1/wallet/balances").build());
        ResponseStatusException ex =
                new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Missing credentials");

        handler.handle(exchange, ex).block();

        assertThat(exchange.getResponse().getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        String body = exchange.getResponse().getBodyAsString().block();
        ApiErrorResponse error = objectMapper.readValue(body, ApiErrorResponse.class);
        assertThat(error.status()).isEqualTo(401);
        assertThat(error.code()).isEqualTo("UNAUTHORIZED");
        assertThat(error.message()).isEqualTo("Missing credentials");
    }

    @Test
    @DisplayName("Should handle 403 Forbidden ResponseStatusException")
    void shouldHandle403Forbidden() throws Exception {
        MockServerWebExchange exchange =
                MockServerWebExchange.from(
                        MockServerHttpRequest.get("/api/v1/wallet/internal").build());
        ResponseStatusException ex = new ResponseStatusException(HttpStatus.FORBIDDEN);

        handler.handle(exchange, ex).block();

        assertThat(exchange.getResponse().getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        String body = exchange.getResponse().getBodyAsString().block();
        ApiErrorResponse error = objectMapper.readValue(body, ApiErrorResponse.class);
        assertThat(error.status()).isEqualTo(403);
        assertThat(error.code()).isEqualTo("FORBIDDEN");
    }

    @Test
    @DisplayName("Should handle 400, 409, and 415 ResponseStatusExceptions")
    void shouldHandle400And409And415() throws Exception {
        assertMappedStatus(HttpStatus.BAD_REQUEST, "INVALID_INPUT");
        assertMappedStatus(HttpStatus.CONFLICT, "DUPLICATE_RESOURCE");
        assertMappedStatus(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "UNSUPPORTED_MEDIA_TYPE");
    }

    private void assertMappedStatus(HttpStatus status, String expectedCode) throws Exception {
        MockServerWebExchange exchange =
                MockServerWebExchange.from(MockServerHttpRequest.post("/api/v1/orders").build());
        handler.handle(exchange, new ResponseStatusException(status)).block();
        assertThat(exchange.getResponse().getStatusCode()).isEqualTo(status);
        String body = exchange.getResponse().getBodyAsString().block();
        ApiErrorResponse error = objectMapper.readValue(body, ApiErrorResponse.class);
        assertThat(error.status()).isEqualTo(status.value());
        assertThat(error.code()).isEqualTo(expectedCode);
    }

    @Test
    @DisplayName("Should handle 429 TooManyRequests ResponseStatusException")
    void shouldHandle429TooManyRequests() throws Exception {
        MockServerWebExchange exchange =
                MockServerWebExchange.from(
                        MockServerHttpRequest.post("/api/v1/auth/login").build());
        ResponseStatusException ex = new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS);

        handler.handle(exchange, ex).block();

        assertThat(exchange.getResponse().getStatusCode()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
        String body = exchange.getResponse().getBodyAsString().block();
        ApiErrorResponse error = objectMapper.readValue(body, ApiErrorResponse.class);
        assertThat(error.status()).isEqualTo(429);
        assertThat(error.code()).isEqualTo("RATE_LIMIT_EXCEEDED");
    }

    @Test
    @DisplayName("Should handle 502 BadGateway and 504 GatewayTimeout ResponseStatusExceptions")
    void shouldHandle502And504ResponseStatusExceptions() throws Exception {
        MockServerWebExchange exchange502 =
                MockServerWebExchange.from(
                        MockServerHttpRequest.get("/api/v1/market/ticker").build());
        ResponseStatusException ex502 = new ResponseStatusException(HttpStatus.BAD_GATEWAY);
        handler.handle(exchange502, ex502).block();
        assertThat(exchange502.getResponse().getStatusCode()).isEqualTo(HttpStatus.BAD_GATEWAY);

        MockServerWebExchange exchange504 =
                MockServerWebExchange.from(
                        MockServerHttpRequest.get("/api/v1/market/ticker").build());
        ResponseStatusException ex504 = new ResponseStatusException(HttpStatus.GATEWAY_TIMEOUT);
        handler.handle(exchange504, ex504).block();
        assertThat(exchange504.getResponse().getStatusCode()).isEqualTo(HttpStatus.GATEWAY_TIMEOUT);
    }

    @Test
    @DisplayName("Should handle unmapped status code (e.g. 418 I'm a teapot) as default status")
    void shouldHandleUnmappedStatusCode() throws Exception {
        MockServerWebExchange exchange =
                MockServerWebExchange.from(
                        MockServerHttpRequest.get("/api/v1/market/ticker").build());
        ResponseStatusException ex = new ResponseStatusException(HttpStatus.I_AM_A_TEAPOT);

        handler.handle(exchange, ex).block();

        assertThat(exchange.getResponse().getStatusCode()).isEqualTo(HttpStatus.I_AM_A_TEAPOT);
        String body = exchange.getResponse().getBodyAsString().block();
        ApiErrorResponse error = objectMapper.readValue(body, ApiErrorResponse.class);
        assertThat(error.status()).isEqualTo(418);
        assertThat(error.code()).isEqualTo("INTERNAL_SERVER_ERROR");
    }

    @Test
    @DisplayName("Should return Mono.error when response is already committed")
    void shouldReturnMonoErrorWhenResponseIsCommitted() {
        MockServerWebExchange exchange =
                MockServerWebExchange.from(
                        MockServerHttpRequest.get("/api/v1/market/ticker").build());
        exchange.getResponse().setComplete().block();

        RuntimeException ex = new RuntimeException("Late error");
        assertThatThrownBy(() -> handler.handle(exchange, ex).block())
                .isInstanceOf(RuntimeException.class)
                .hasMessage("Late error");
    }
}
