package com.cryptoexchange.marketdata.exception;

import com.cryptoexchange.common.constant.HeaderConstants;
import com.cryptoexchange.common.enums.ErrorCode;
import com.cryptoexchange.common.exception.BusinessException;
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
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

/**
 * Global exception handler translating market data controller errors into standardized RFC 7807
 * problem details envelopes.
 */
@RestControllerAdvice
public class MarketDataExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(MarketDataExceptionHandler.class);

    private final ObjectProvider<Tracer> tracerProvider;

    public MarketDataExceptionHandler(ObjectProvider<Tracer> tracerProvider) {
        this.tracerProvider = tracerProvider;
    }

    /** Translates domain business exceptions into their declared HTTP status. */
    @ExceptionHandler(BusinessException.class)
    public ResponseEntity<ApiErrorResponse> handleBusinessException(
            BusinessException ex, HttpServletRequest request) {
        String traceId = resolveTraceId(request);
        ErrorCode code = ex.getErrorCode();
        log.debug(
                "Business exception on request {} [traceId={}]: [{}] {}",
                request.getRequestURI(),
                traceId,
                code,
                ex.getMessage());
        return buildErrorResponse(
                HttpStatus.valueOf(code.getHttpStatus()),
                code,
                ex.getMessage(),
                request,
                traceId,
                List.of());
    }

    /** Translates illegal argument / domain validation exceptions into HTTP 400. */
    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<ApiErrorResponse> handleIllegalArgumentException(
            IllegalArgumentException ex, HttpServletRequest request) {
        return buildInvalidInputResponse(ex.getMessage(), request);
    }

    /** Translates missing required query parameters into HTTP 400. */
    @ExceptionHandler(MissingServletRequestParameterException.class)
    public ResponseEntity<ApiErrorResponse> handleMissingParameterException(
            MissingServletRequestParameterException ex, HttpServletRequest request) {
        String message =
                "Required query parameter '%s' is missing".formatted(ex.getParameterName());
        return buildInvalidInputResponse(message, request);
    }

    /** Translates query/path parameter type conversion failures into HTTP 400. */
    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    public ResponseEntity<ApiErrorResponse> handleTypeMismatchException(
            MethodArgumentTypeMismatchException ex, HttpServletRequest request) {
        String message =
                "Invalid value '%s' for query parameter '%s'"
                        .formatted(ex.getValue(), ex.getName());
        return buildInvalidInputResponse(message, request);
    }

    private ResponseEntity<ApiErrorResponse> buildInvalidInputResponse(
            String message, HttpServletRequest request) {
        String traceId = resolveTraceId(request);
        log.debug(
                "Invalid request input on {} [traceId={}]: {}",
                request.getRequestURI(),
                traceId,
                message);
        return buildErrorResponse(
                HttpStatus.BAD_REQUEST,
                ErrorCode.INVALID_INPUT,
                message,
                request,
                traceId,
                List.of());
    }

    /** Translates bean validation failures into HTTP 400. */
    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ApiErrorResponse> handleValidationException(
            MethodArgumentNotValidException ex, HttpServletRequest request) {
        String traceId = resolveTraceId(request);
        List<ValidationError> errors = new ArrayList<>();
        for (FieldError fieldError : ex.getBindingResult().getFieldErrors()) {
            errors.add(
                    new ValidationError(
                            fieldError.getField(),
                            fieldError.getDefaultMessage(),
                            fieldError.getRejectedValue()));
        }

        return buildErrorResponse(
                HttpStatus.BAD_REQUEST,
                ErrorCode.INVALID_INPUT,
                "Validation failed",
                request,
                traceId,
                errors);
    }

    /** Translates datastore connectivity or timeout failures into HTTP 503. */
    @ExceptionHandler(DataAccessException.class)
    public ResponseEntity<ApiErrorResponse> handleDataAccessException(
            DataAccessException ex, HttpServletRequest request) {
        String traceId = resolveTraceId(request);
        log.warn(
                "Data store failure processing request {} [traceId={}]: {}",
                request.getRequestURI(),
                traceId,
                ex.getMessage());

        return buildErrorResponse(
                HttpStatus.SERVICE_UNAVAILABLE,
                ErrorCode.SERVICE_UNAVAILABLE,
                "Market data service is temporarily unavailable",
                request,
                traceId,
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
                traceId,
                List.of());
    }

    private ResponseEntity<ApiErrorResponse> buildErrorResponse(
            HttpStatus status,
            ErrorCode errorCode,
            String message,
            HttpServletRequest request,
            String traceId,
            List<ValidationError> errors) {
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
        Object existing = request.getAttribute(HeaderConstants.X_TRACE_ID);
        if (existing instanceof String str && !str.isBlank()) {
            return str;
        }

        String incomingTrace = request.getHeader(HeaderConstants.X_TRACE_ID);
        if (incomingTrace != null && !incomingTrace.isBlank()) {
            String resolved = incomingTrace.trim();
            request.setAttribute(HeaderConstants.X_TRACE_ID, resolved);
            return resolved;
        }
        String spanTraceId = extractSpanTraceId();
        if (spanTraceId != null) {
            request.setAttribute(HeaderConstants.X_TRACE_ID, spanTraceId);
            return spanTraceId;
        }
        String traceparent = request.getHeader(HeaderConstants.TRACEPARENT);
        if (traceparent != null && traceparent.startsWith("00-") && traceparent.length() >= 35) {
            String resolved = traceparent.substring(3, 35);
            request.setAttribute(HeaderConstants.X_TRACE_ID, resolved);
            return resolved;
        }
        String randomTraceId = UUID.randomUUID().toString().replace("-", "");
        request.setAttribute(HeaderConstants.X_TRACE_ID, randomTraceId);
        return randomTraceId;
    }

    private String extractSpanTraceId() {
        Tracer tracer = tracerProvider.getIfAvailable();
        if (tracer == null) {
            return null;
        }
        io.micrometer.tracing.Span currentSpan = tracer.currentSpan();
        if (currentSpan == null) {
            return null;
        }
        return currentSpan.context().traceId();
    }
}
