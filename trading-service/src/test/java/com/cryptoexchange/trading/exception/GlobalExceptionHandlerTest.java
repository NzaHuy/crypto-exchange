package com.cryptoexchange.trading.exception;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.cryptoexchange.common.constant.HeaderConstants;
import com.cryptoexchange.common.enums.ErrorCode;
import com.cryptoexchange.common.exception.BusinessException;
import com.cryptoexchange.common.exception.ResourceNotFoundException;
import com.cryptoexchange.common.response.ApiErrorResponse;
import io.micrometer.tracing.Span;
import io.micrometer.tracing.TraceContext;
import io.micrometer.tracing.Tracer;
import java.util.Objects;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.core.MethodParameter;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.mock.http.MockHttpInputMessage;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.validation.BeanPropertyBindingResult;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

class GlobalExceptionHandlerTest {

    private ObjectProvider<Tracer> tracerProvider;
    private Tracer tracer;
    private GlobalExceptionHandler exceptionHandler;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        tracerProvider = mock(ObjectProvider.class);
        tracer = mock(Tracer.class);
        when(tracerProvider.getIfAvailable()).thenReturn(tracer);
        exceptionHandler = new GlobalExceptionHandler(tracerProvider);
    }

    @Test
    @DisplayName(
            "handleBusinessException translates ResourceNotFoundException to 404 ApiErrorResponse")
    void shouldHandleResourceNotFoundException() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setRequestURI("/pairs/UNKNOWN");
        request.addHeader(HeaderConstants.X_TRACE_ID, "trace-abc-123");

        ResourceNotFoundException ex =
                new ResourceNotFoundException(
                        ErrorCode.TRADING_PAIR_NOT_FOUND, "Trading pair not found: UNKNOWN");

        ResponseEntity<ApiErrorResponse> response =
                exceptionHandler.handleBusinessException(ex, request);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        ApiErrorResponse body = Objects.requireNonNull(response.getBody());
        assertThat(body.status()).isEqualTo(404);
        assertThat(body.code()).isEqualTo("TRADING_PAIR_NOT_FOUND");
        assertThat(body.message()).isEqualTo("Trading pair not found: UNKNOWN");
        assertThat(body.path()).isEqualTo("/pairs/UNKNOWN");
        assertThat(body.traceId()).isEqualTo("trace-abc-123");
        assertThat(body.errors()).isEmpty();
    }

    @Test
    @DisplayName(
            "handleValidationException translates validation failures and masks sensitive fields")
    void shouldHandleValidationExceptionAndMaskSensitiveFields() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setRequestURI("/orders");

        Object target = new Object();
        BeanPropertyBindingResult bindingResult =
                new BeanPropertyBindingResult(target, "orderRequest");
        bindingResult.addError(
                new FieldError(
                        "orderRequest", "password", "secret123", false, null, null, "Too weak"));
        bindingResult.addError(
                new FieldError(
                        "orderRequest", "symbol", "INVALID", false, null, null, "Invalid format"));

        MethodParameter methodParameter = mock(MethodParameter.class);
        MethodArgumentNotValidException ex =
                new MethodArgumentNotValidException(methodParameter, bindingResult);

        ResponseEntity<ApiErrorResponse> response =
                exceptionHandler.handleValidationException(ex, request);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        ApiErrorResponse body = Objects.requireNonNull(response.getBody());
        assertThat(body.code()).isEqualTo(ErrorCode.INVALID_INPUT.name());
        assertThat(body.errors()).hasSize(2);

        var passwordError =
                body.errors().stream()
                        .filter(e -> e.field().equals("password"))
                        .findFirst()
                        .orElseThrow();
        assertThat(passwordError.rejectedValue()).isEqualTo("[PROTECTED]");

        var symbolError =
                body.errors().stream()
                        .filter(e -> e.field().equals("symbol"))
                        .findFirst()
                        .orElseThrow();
        assertThat(symbolError.rejectedValue()).isEqualTo("INVALID");
    }

    @Test
    @DisplayName("handleTypeMismatch translates type mismatch into 400 Bad Request")
    void shouldHandleTypeMismatch() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setRequestURI("/pairs/test");

        MethodParameter methodParameter = mock(MethodParameter.class);
        MethodArgumentTypeMismatchException ex =
                new MethodArgumentTypeMismatchException(
                        "invalid_value",
                        Integer.class,
                        "id",
                        methodParameter,
                        new IllegalArgumentException());

        ResponseEntity<ApiErrorResponse> response =
                exceptionHandler.handleTypeMismatch(ex, request);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        ApiErrorResponse body = Objects.requireNonNull(response.getBody());
        assertThat(body.code()).isEqualTo(ErrorCode.INVALID_INPUT.name());
        assertThat(body.message()).contains("Invalid parameter value for: id");
    }

    @Test
    @DisplayName("handleUnreadableMessage translates malformed body into 400 Bad Request")
    void shouldHandleUnreadableMessage() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setRequestURI("/pairs");

        HttpMessageNotReadableException ex =
                new HttpMessageNotReadableException(
                        "JSON parse error", new MockHttpInputMessage(new byte[0]));

        ResponseEntity<ApiErrorResponse> response =
                exceptionHandler.handleUnreadableMessage(ex, request);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        ApiErrorResponse body = Objects.requireNonNull(response.getBody());
        assertThat(body.code()).isEqualTo(ErrorCode.INVALID_INPUT.name());
    }

    @Test
    @DisplayName(
            "handleGeneralException translates unhandled exceptions into 500 Internal Server Error")
    void shouldHandleGeneralException() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setRequestURI("/pairs/crash");

        RuntimeException ex = new RuntimeException("Unexpected DB explosion");

        ResponseEntity<ApiErrorResponse> response =
                exceptionHandler.handleGeneralException(ex, request);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR);
        ApiErrorResponse body = Objects.requireNonNull(response.getBody());
        assertThat(body.code()).isEqualTo(ErrorCode.INTERNAL_SERVER_ERROR.name());
        assertThat(body.message()).isEqualTo("An internal server error occurred");
        assertThat(body.traceId())
                .isNotBlank()
                .isEqualTo(request.getAttribute(HeaderConstants.X_TRACE_ID));
    }

    @Test
    @DisplayName("resolveTraceId extracts traceId from currentSpan when header is absent")
    void shouldExtractTraceIdFromCurrentSpan() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setRequestURI("/pairs/BTC_USDT");

        Span span = mock(Span.class);
        TraceContext context = mock(TraceContext.class);
        when(tracer.currentSpan()).thenReturn(span);
        when(span.context()).thenReturn(context);
        when(context.traceId()).thenReturn("span-trace-456");

        BusinessException ex = new BusinessException(ErrorCode.INTERNAL_SERVER_ERROR, "err");

        ResponseEntity<ApiErrorResponse> response =
                exceptionHandler.handleBusinessException(ex, request);

        ApiErrorResponse body = Objects.requireNonNull(response.getBody());
        assertThat(body.traceId()).isEqualTo("span-trace-456");
    }

    @Test
    @DisplayName(
            "resolveTraceId extracts traceId from traceparent header when tracer and X-Trace-Id absent")
    void shouldExtractTraceIdFromTraceparent() {
        when(tracer.currentSpan()).thenReturn(null);

        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setRequestURI("/pairs/BTC_USDT");
        request.addHeader(
                HeaderConstants.TRACEPARENT,
                "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01");

        BusinessException ex = new BusinessException(ErrorCode.INTERNAL_SERVER_ERROR, "err");

        ResponseEntity<ApiErrorResponse> response =
                exceptionHandler.handleBusinessException(ex, request);

        ApiErrorResponse body = Objects.requireNonNull(response.getBody());
        assertThat(body.traceId()).isEqualTo("4bf92f3577b34da6a3ce929d0e0e4736");
    }

    @Test
    @DisplayName("resolveTraceId generates random fallback traceId when all sources absent")
    void shouldGenerateFallbackTraceId() {
        when(tracerProvider.getIfAvailable()).thenReturn(null);

        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setRequestURI("/pairs/BTC_USDT");

        BusinessException ex = new BusinessException(ErrorCode.INTERNAL_SERVER_ERROR, "err");

        ResponseEntity<ApiErrorResponse> response =
                exceptionHandler.handleBusinessException(ex, request);

        ApiErrorResponse body = Objects.requireNonNull(response.getBody());
        assertThat(body.traceId()).isNotBlank().hasSize(32);
        assertThat(body.traceId()).isEqualTo(request.getAttribute(HeaderConstants.X_TRACE_ID));
    }

    @Test
    @DisplayName("resolveTraceId reuses cached traceId from request attribute across invocations")
    void shouldReuseCachedTraceIdFromRequestAttribute() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setRequestURI("/pairs/BTC_USDT");
        request.setAttribute(HeaderConstants.X_TRACE_ID, "cached-trace-999");

        BusinessException ex = new BusinessException(ErrorCode.INTERNAL_SERVER_ERROR, "err");

        ResponseEntity<ApiErrorResponse> response =
                exceptionHandler.handleBusinessException(ex, request);

        ApiErrorResponse body = Objects.requireNonNull(response.getBody());
        assertThat(body.traceId()).isEqualTo("cached-trace-999");
    }
}
