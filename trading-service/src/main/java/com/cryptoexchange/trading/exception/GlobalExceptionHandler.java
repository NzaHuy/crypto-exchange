package com.cryptoexchange.trading.exception;

import com.cryptoexchange.common.constant.HeaderConstants;
import com.cryptoexchange.common.enums.ErrorCode;
import com.cryptoexchange.common.exception.BusinessException;
import com.cryptoexchange.common.response.ApiErrorResponse;
import com.cryptoexchange.common.response.ValidationError;
import io.micrometer.tracing.Span;
import io.micrometer.tracing.Tracer;
import jakarta.servlet.http.HttpServletRequest;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

/**
 * Global exception handler translating application errors into standardized RFC 7807 problem
 * details with distributed tracing correlation IDs per ADR 0005, ADR 0010, and ADR 0013.
 */
@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);
    private static final String SENSITIVE_MASK = "[PROTECTED]";
    private static final Pattern SAFE_TRACE_ID_PATTERN = Pattern.compile("^[a-zA-Z0-9_-]{1,64}$");

    private final ObjectProvider<Tracer> tracerProvider;

    public GlobalExceptionHandler(ObjectProvider<Tracer> tracerProvider) {
        this.tracerProvider = tracerProvider;
    }

    private static boolean isSensitiveField(String fieldName) {
        if (fieldName == null) {
            return false;
        }
        String lower = fieldName.toLowerCase(Locale.ROOT);
        return lower.contains("password")
                || lower.contains("secret")
                || lower.contains("token")
                || lower.contains("totp");
    }

    /** Translates domain business exceptions into their declared HTTP status. */
    @ExceptionHandler(BusinessException.class)
    public ResponseEntity<ApiErrorResponse> handleBusinessException(
            BusinessException ex, HttpServletRequest request) {
        ErrorCode code = ex.getErrorCode();
        return buildErrorResponse(
                HttpStatus.valueOf(code.getHttpStatus()),
                code,
                ex.getMessage(),
                request,
                List.of());
    }

    /** Translates bean validation failures into HTTP 400 with masked sensitive credentials. */
    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ApiErrorResponse> handleValidationException(
            MethodArgumentNotValidException ex, HttpServletRequest request) {
        List<ValidationError> errors = new ArrayList<>();
        for (FieldError fieldError : ex.getBindingResult().getFieldErrors()) {
            Object rejectedValue = fieldError.getRejectedValue();
            if (isSensitiveField(fieldError.getField())) {
                rejectedValue = SENSITIVE_MASK;
            }
            errors.add(
                    new ValidationError(
                            fieldError.getField(), fieldError.getDefaultMessage(), rejectedValue));
        }

        return buildErrorResponse(
                HttpStatus.BAD_REQUEST,
                ErrorCode.INVALID_INPUT,
                "Validation failed",
                request,
                errors);
    }

    /** Translates path variable or query parameter type mismatches into HTTP 400. */
    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    public ResponseEntity<ApiErrorResponse> handleTypeMismatch(
            MethodArgumentTypeMismatchException ex, HttpServletRequest request) {
        return buildErrorResponse(
                HttpStatus.BAD_REQUEST,
                ErrorCode.INVALID_INPUT,
                "Invalid parameter value for: " + ex.getName(),
                request,
                List.of());
    }

    /** Translates unreadable HTTP message bodies into HTTP 400. */
    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<ApiErrorResponse> handleUnreadableMessage(
            HttpMessageNotReadableException ex, HttpServletRequest request) {
        return buildErrorResponse(
                HttpStatus.BAD_REQUEST,
                ErrorCode.INVALID_INPUT,
                "Malformed or unreadable request body",
                request,
                List.of());
    }

    /** Fallback translating unhandled exceptions into HTTP 500. */
    @ExceptionHandler(Exception.class)
    public ResponseEntity<ApiErrorResponse> handleGeneralException(
            Exception ex, HttpServletRequest request) {
        String traceId = resolveTraceId(request);
        log.error(
                "Unhandled exception processing request {} [traceId={}]",
                request.getRequestURI(),
                traceId,
                ex);

        return buildErrorResponse(
                HttpStatus.INTERNAL_SERVER_ERROR,
                ErrorCode.INTERNAL_SERVER_ERROR,
                "An internal server error occurred",
                request,
                List.of(),
                traceId);
    }

    private ResponseEntity<ApiErrorResponse> buildErrorResponse(
            HttpStatus status,
            ErrorCode errorCode,
            String message,
            HttpServletRequest request,
            List<ValidationError> errors) {
        return buildErrorResponse(
                status, errorCode, message, request, errors, resolveTraceId(request));
    }

    private ResponseEntity<ApiErrorResponse> buildErrorResponse(
            HttpStatus status,
            ErrorCode errorCode,
            String message,
            HttpServletRequest request,
            List<ValidationError> errors,
            String traceId) {
        ApiErrorResponse body =
                ApiErrorResponse.of(
                        status.value(),
                        errorCode.name(),
                        message,
                        request.getRequestURI(),
                        traceId,
                        errors != null ? errors : List.of());
        return ResponseEntity.status(status).body(body);
    }

    private String resolveTraceId(HttpServletRequest request) {
        Object cachedTraceId = request.getAttribute(HeaderConstants.X_TRACE_ID);
        if (cachedTraceId instanceof String s && !s.isBlank()) {
            return s;
        }

        String incomingTrace = request.getHeader(HeaderConstants.X_TRACE_ID);
        if (incomingTrace != null && !incomingTrace.isBlank()) {
            String trimmed = incomingTrace.trim();
            if (SAFE_TRACE_ID_PATTERN.matcher(trimmed).matches()) {
                request.setAttribute(HeaderConstants.X_TRACE_ID, trimmed);
                return trimmed;
            }
        }
        String spanTraceId = extractSpanTraceId();
        if (spanTraceId != null) {
            request.setAttribute(HeaderConstants.X_TRACE_ID, spanTraceId);
            return spanTraceId;
        }
        String traceparent = request.getHeader(HeaderConstants.TRACEPARENT);
        if (traceparent != null && traceparent.startsWith("00-") && traceparent.length() >= 35) {
            String extracted = traceparent.substring(3, 35);
            request.setAttribute(HeaderConstants.X_TRACE_ID, extracted);
            return extracted;
        }
        String fallback = UUID.randomUUID().toString().replace("-", "");
        request.setAttribute(HeaderConstants.X_TRACE_ID, fallback);
        return fallback;
    }

    private String extractSpanTraceId() {
        Tracer tracer = tracerProvider.getIfAvailable();
        if (tracer == null) {
            return null;
        }
        Span currentSpan = tracer.currentSpan();
        if (currentSpan == null) {
            return null;
        }
        return currentSpan.context().traceId();
    }
}
