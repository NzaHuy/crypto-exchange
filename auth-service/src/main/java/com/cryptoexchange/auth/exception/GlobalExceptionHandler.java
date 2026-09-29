package com.cryptoexchange.auth.exception;

import com.cryptoexchange.common.constant.HeaderConstants;
import com.cryptoexchange.common.enums.ErrorCode;
import com.cryptoexchange.common.exception.BusinessException;
import com.cryptoexchange.common.exception.DuplicateResourceException;
import com.cryptoexchange.common.response.ApiErrorResponse;
import com.cryptoexchange.common.response.ValidationError;
import io.micrometer.tracing.Tracer;
import jakarta.servlet.http.HttpServletRequest;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * Global exception handler translating application errors into standardized RFC 7807 problem
 * details.
 */
@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);
    private static final String SENSITIVE_MASK = "[PROTECTED]";

    private final ObjectProvider<Tracer> tracerProvider;

    public GlobalExceptionHandler(ObjectProvider<Tracer> tracerProvider) {
        this.tracerProvider = tracerProvider;
    }

    /** Translates bean validation failures into HTTP 400 with masked sensitive credentials. */
    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ApiErrorResponse> handleValidationException(
            MethodArgumentNotValidException ex, HttpServletRequest request) {
        List<ValidationError> errors = new ArrayList<>();
        for (FieldError fieldError : ex.getBindingResult().getFieldErrors()) {
            Object rejectedValue = fieldError.getRejectedValue();
            if (fieldError.getField().equalsIgnoreCase("password")) {
                rejectedValue = SENSITIVE_MASK;
            }
            errors.add(
                    new ValidationError(
                            fieldError.getField(), fieldError.getDefaultMessage(), rejectedValue));
        }

        String traceId = resolveTraceId(request);
        ApiErrorResponse body =
                ApiErrorResponse.of(
                        HttpStatus.BAD_REQUEST.value(),
                        ErrorCode.INVALID_INPUT.name(),
                        "Validation failed",
                        request.getRequestURI(),
                        traceId,
                        errors);

        return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(body);
    }

    /** Translates unreadable HTTP message bodies into HTTP 400. */
    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<ApiErrorResponse> handleUnreadableMessage(
            HttpMessageNotReadableException ex, HttpServletRequest request) {
        String traceId = resolveTraceId(request);
        ApiErrorResponse body =
                ApiErrorResponse.of(
                        HttpStatus.BAD_REQUEST.value(),
                        ErrorCode.INVALID_INPUT.name(),
                        "Malformed or unreadable request body",
                        request.getRequestURI(),
                        traceId,
                        List.of());

        return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(body);
    }

    /** Translates duplicate resource exceptions into HTTP 409. */
    @ExceptionHandler(DuplicateResourceException.class)
    public ResponseEntity<ApiErrorResponse> handleDuplicateResource(
            DuplicateResourceException ex, HttpServletRequest request) {
        String traceId = resolveTraceId(request);
        ApiErrorResponse body =
                ApiErrorResponse.of(
                        HttpStatus.CONFLICT.value(),
                        ex.getErrorCode().name(),
                        ex.getMessage(),
                        request.getRequestURI(),
                        traceId,
                        List.of());

        return ResponseEntity.status(HttpStatus.CONFLICT).body(body);
    }

    /** Fallback translating database unique constraint violations into HTTP 409. */
    @ExceptionHandler(DataIntegrityViolationException.class)
    public ResponseEntity<ApiErrorResponse> handleDataIntegrityViolation(
            DataIntegrityViolationException ex, HttpServletRequest request) {
        String traceId = resolveTraceId(request);
        ApiErrorResponse body =
                ApiErrorResponse.of(
                        HttpStatus.CONFLICT.value(),
                        ErrorCode.USER_ALREADY_EXISTS.name(),
                        "User with this email or username already exists",
                        request.getRequestURI(),
                        traceId,
                        List.of());

        return ResponseEntity.status(HttpStatus.CONFLICT).body(body);
    }

    /** Translates domain business exceptions into their declared HTTP status. */
    @ExceptionHandler(BusinessException.class)
    public ResponseEntity<ApiErrorResponse> handleBusinessException(
            BusinessException ex, HttpServletRequest request) {
        String traceId = resolveTraceId(request);
        ErrorCode code = ex.getErrorCode();
        ApiErrorResponse body =
                ApiErrorResponse.of(
                        code.getHttpStatus(),
                        code.name(),
                        ex.getMessage(),
                        request.getRequestURI(),
                        traceId,
                        List.of());

        return ResponseEntity.status(code.getHttpStatus()).body(body);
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

        ApiErrorResponse body =
                ApiErrorResponse.of(
                        HttpStatus.INTERNAL_SERVER_ERROR.value(),
                        ErrorCode.INTERNAL_SERVER_ERROR.name(),
                        "An internal server error occurred",
                        request.getRequestURI(),
                        traceId,
                        List.of());

        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(body);
    }

    private String resolveTraceId(HttpServletRequest request) {
        String incomingTrace = request.getHeader(HeaderConstants.X_TRACE_ID);
        if (incomingTrace != null && !incomingTrace.isBlank()) {
            return incomingTrace.trim();
        }
        Tracer tracer = tracerProvider.getIfAvailable();
        if (tracer != null) {
            io.micrometer.tracing.Span currentSpan = tracer.currentSpan();
            if (currentSpan != null && currentSpan.context() != null) {
                return currentSpan.context().traceId();
            }
        }
        String traceparent = request.getHeader(HeaderConstants.TRACEPARENT);
        if (traceparent != null && traceparent.startsWith("00-") && traceparent.length() >= 35) {
            return traceparent.substring(3, 35);
        }
        return UUID.randomUUID().toString().replace("-", "");
    }
}
