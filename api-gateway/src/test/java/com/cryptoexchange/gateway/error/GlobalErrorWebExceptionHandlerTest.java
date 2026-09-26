package com.cryptoexchange.gateway.error;

import static org.assertj.core.api.Assertions.assertThat;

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
}
