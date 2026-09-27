package com.cryptoexchange.gateway.error;

import static org.assertj.core.api.Assertions.assertThat;

import com.cryptoexchange.common.constant.HeaderConstants;
import com.cryptoexchange.common.enums.ErrorCode;
import com.cryptoexchange.common.response.ApiErrorResponse;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;

class ErrorResponseRendererTest {

    private ErrorResponseRenderer renderer;
    private ObjectMapper objectMapper;

    @BeforeEach
    void setUp() {
        objectMapper = new ObjectMapper();
        renderer = new ErrorResponseRenderer(objectMapper);
    }

    @Test
    @DisplayName("Should render ApiErrorResponse with correct status, headers, and body")
    void shouldRenderApiErrorResponse() throws Exception {
        MockServerWebExchange exchange =
                MockServerWebExchange.from(
                        MockServerHttpRequest.get("/api/v1/test")
                                .header(HeaderConstants.X_TRACE_ID, "test-trace-id")
                                .build());

        renderer.render(
                        exchange,
                        HttpStatus.NOT_FOUND,
                        ErrorCode.RESOURCE_NOT_FOUND,
                        "Route not found")
                .block();

        assertThat(exchange.getResponse().getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(exchange.getResponse().getHeaders().getContentType())
                .isEqualTo(MediaType.APPLICATION_JSON);
        assertThat(exchange.getResponse().getHeaders().getFirst(HeaderConstants.X_TRACE_ID))
                .isEqualTo("test-trace-id");

        String responseBody = exchange.getResponse().getBodyAsString().block();
        assertThat(responseBody).isNotNull();

        ApiErrorResponse apiError = objectMapper.readValue(responseBody, ApiErrorResponse.class);
        assertThat(apiError.status()).isEqualTo(404);
        assertThat(apiError.code()).isEqualTo("RESOURCE_NOT_FOUND");
        assertThat(apiError.message()).isEqualTo("Route not found");
        assertThat(apiError.path()).isEqualTo("/api/v1/test");
        assertThat(apiError.traceId()).isEqualTo("test-trace-id");
    }

    @Test
    @DisplayName("Should fallback to requestId when X-Trace-Id is not present")
    void shouldFallbackToRequestId() throws Exception {
        MockServerWebExchange exchange =
                MockServerWebExchange.from(MockServerHttpRequest.get("/api/v1/test").build());

        renderer.render(
                        exchange,
                        HttpStatus.BAD_GATEWAY,
                        ErrorCode.SERVICE_UNAVAILABLE,
                        "Service down")
                .block();

        assertThat(exchange.getResponse().getStatusCode()).isEqualTo(HttpStatus.BAD_GATEWAY);
        String responseBody = exchange.getResponse().getBodyAsString().block();
        ApiErrorResponse apiError = objectMapper.readValue(responseBody, ApiErrorResponse.class);
        assertThat(apiError.traceId()).isEqualTo(exchange.getRequest().getId());
    }
}
