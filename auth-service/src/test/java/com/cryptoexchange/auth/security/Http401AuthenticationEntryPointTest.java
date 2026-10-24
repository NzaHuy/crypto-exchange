package com.cryptoexchange.auth.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.cryptoexchange.common.constant.HeaderConstants;
import com.cryptoexchange.common.enums.ErrorCode;
import com.cryptoexchange.common.response.ApiErrorResponse;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.micrometer.tracing.Span;
import io.micrometer.tracing.TraceContext;
import io.micrometer.tracing.Tracer;
import java.io.IOException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.InsufficientAuthenticationException;

class Http401AuthenticationEntryPointTest {

    private ObjectMapper objectMapper;
    private Tracer tracer;

    @SuppressWarnings("unchecked")
    private ObjectProvider<Tracer> tracerProvider = mock(ObjectProvider.class);

    private Http401AuthenticationEntryPoint entryPoint;

    @BeforeEach
    void setUp() {
        objectMapper = new ObjectMapper();
        tracer = mock(Tracer.class);
        when(tracerProvider.getIfAvailable()).thenReturn(tracer);
        entryPoint = new Http401AuthenticationEntryPoint(objectMapper, tracerProvider);
    }

    @Test
    @DisplayName("Should write 401 UNAUTHORIZED envelope when no request attributes are present")
    void shouldWriteUnauthorizedEnvelopeWhenNoErrorCodeSet() throws IOException {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/auth/me");
        MockHttpServletResponse response = new MockHttpServletResponse();

        entryPoint.commence(
                request,
                response,
                new InsufficientAuthenticationException("Full authentication is required"));

        assertThat(response.getStatus()).isEqualTo(401);
        assertThat(response.getContentType()).contains("application/json");

        ApiErrorResponse body =
                objectMapper.readValue(response.getContentAsString(), ApiErrorResponse.class);
        assertThat(body.status()).isEqualTo(401);
        assertThat(body.code()).isEqualTo("UNAUTHORIZED");
        assertThat(body.message())
                .isEqualTo("Authentication credentials are required to access this resource");
        assertThat(body.path()).isEqualTo("/api/v1/auth/me");
        assertThat(body.traceId()).isNotBlank();
    }

    @Test
    @DisplayName("Should write 401 TOKEN_EXPIRED envelope when token expired attribute is set")
    void shouldWriteTokenExpiredEnvelopeWhenTokenExpiredAttributeSet() throws IOException {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/auth/me");
        request.setAttribute(SecurityConstants.AUTH_ERROR_CODE, ErrorCode.TOKEN_EXPIRED);
        MockHttpServletResponse response = new MockHttpServletResponse();

        entryPoint.commence(
                request, response, new ExpiredTokenException("Access token has expired"));

        assertThat(response.getStatus()).isEqualTo(401);

        ApiErrorResponse body =
                objectMapper.readValue(response.getContentAsString(), ApiErrorResponse.class);
        assertThat(body.status()).isEqualTo(401);
        assertThat(body.code()).isEqualTo("TOKEN_EXPIRED");
        assertThat(body.message()).isEqualTo("Authentication token has expired");
        assertThat(body.path()).isEqualTo("/api/v1/auth/me");
    }

    @Test
    @DisplayName("Should write 401 TOKEN_INVALID envelope when token invalid attribute is set")
    void shouldWriteTokenInvalidEnvelopeWhenTokenInvalidAttributeSet() throws IOException {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/auth/me");
        request.setAttribute(SecurityConstants.AUTH_ERROR_CODE, ErrorCode.TOKEN_INVALID);
        MockHttpServletResponse response = new MockHttpServletResponse();

        entryPoint.commence(
                request, response, new InvalidTokenException("Invalid JWT signature or structure"));

        assertThat(response.getStatus()).isEqualTo(401);

        ApiErrorResponse body =
                objectMapper.readValue(response.getContentAsString(), ApiErrorResponse.class);
        assertThat(body.status()).isEqualTo(401);
        assertThat(body.code()).isEqualTo("TOKEN_INVALID");
        assertThat(body.message()).isEqualTo("Invalid or malformed authentication token");
        assertThat(body.path()).isEqualTo("/api/v1/auth/me");
    }

    @Test
    @DisplayName("Should prioritize X-Trace-Id header from request")
    void shouldIncludeTraceIdFromHeaderInErrorResponse() throws IOException {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/auth/me");
        request.addHeader(HeaderConstants.X_TRACE_ID, "trace-abc-12345");
        MockHttpServletResponse response = new MockHttpServletResponse();

        entryPoint.commence(
                request, response, new InsufficientAuthenticationException("Missing token"));

        ApiErrorResponse body =
                objectMapper.readValue(response.getContentAsString(), ApiErrorResponse.class);
        assertThat(body.traceId()).isEqualTo("trace-abc-12345");
    }

    @Test
    @DisplayName("Should reject unsafe or malformed X-Trace-Id header and fallback")
    void shouldRejectUnsafeTraceIdHeaderAndFallback() throws IOException {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/auth/me");
        request.addHeader(HeaderConstants.X_TRACE_ID, "injected\r\nFAKE-LOG");
        MockHttpServletResponse response = new MockHttpServletResponse();

        entryPoint.commence(
                request, response, new InsufficientAuthenticationException("Missing token"));

        ApiErrorResponse body =
                objectMapper.readValue(response.getContentAsString(), ApiErrorResponse.class);
        assertThat(body.traceId()).isNotEqualTo("injected\r\nFAKE-LOG");
        assertThat(body.traceId()).matches("^[a-zA-Z0-9_-]+$");
    }

    @Test
    @DisplayName("Should fallback to active Tracer span traceId when header is absent")
    void shouldFallbackToTracerCurrentSpanTraceId() throws IOException {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/auth/me");
        MockHttpServletResponse response = new MockHttpServletResponse();

        Span span = mock(Span.class);
        TraceContext traceContext = mock(TraceContext.class);
        when(tracer.currentSpan()).thenReturn(span);
        when(span.context()).thenReturn(traceContext);
        when(traceContext.traceId()).thenReturn("micrometer-span-trace-id");

        entryPoint.commence(
                request, response, new InsufficientAuthenticationException("Missing token"));

        ApiErrorResponse body =
                objectMapper.readValue(response.getContentAsString(), ApiErrorResponse.class);
        assertThat(body.traceId()).isEqualTo("micrometer-span-trace-id");
    }

    @Test
    @DisplayName("Should fallback to traceparent header when X-Trace-Id and Tracer are absent")
    void shouldFallbackToTraceparentHeader() throws IOException {
        when(tracerProvider.getIfAvailable()).thenReturn(null);

        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/auth/me");
        request.addHeader(
                HeaderConstants.TRACEPARENT,
                "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01");
        MockHttpServletResponse response = new MockHttpServletResponse();

        entryPoint.commence(
                request, response, new InsufficientAuthenticationException("Missing token"));

        ApiErrorResponse body =
                objectMapper.readValue(response.getContentAsString(), ApiErrorResponse.class);
        assertThat(body.traceId()).isEqualTo("4bf92f3577b34da6a3ce929d0e0e4736");
    }

    @Test
    @DisplayName("Should fallback to UNAUTHORIZED on non-ErrorCode attribute")
    void shouldFallbackToUnauthorizedOnNonErrorCodeAttribute() throws IOException {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/auth/me");
        request.setAttribute(SecurityConstants.AUTH_ERROR_CODE, "NON_ENUM_VALUE");
        MockHttpServletResponse response = new MockHttpServletResponse();

        entryPoint.commence(
                request, response, new InsufficientAuthenticationException("Auth required"));

        ApiErrorResponse body =
                objectMapper.readValue(response.getContentAsString(), ApiErrorResponse.class);
        assertThat(body.code()).isEqualTo("UNAUTHORIZED");
    }
}
