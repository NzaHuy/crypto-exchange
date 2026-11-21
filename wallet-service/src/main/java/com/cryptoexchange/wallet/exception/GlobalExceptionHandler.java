package com.cryptoexchange.wallet.exception;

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
import java.util.UUID;
import java.util.regex.Pattern;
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
    private static final Pattern SAFE_TRACE_ID_PATTERN = Pattern.compile("^[a-zA-Z0-9_-]{1,64}$");

    private final ObjectProvider<Tracer> tracerProvider;

    public GlobalExceptionHandler(ObjectProvider<Tracer> tracerProvider) {
        this.tracerProvider = tracerProvider;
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
                            String.valueOf(fieldError.getRejectedValue())));
        }

        log.warn(
                "Validation failure on {} [traceId={}]: {} field errors",
                request.getRequestURI(),
                traceId,
                errors.size());

        ApiErrorResponse body =
                ApiErrorResponse.of(
                        HttpStatus.BAD_REQUEST.value(),
                        ErrorCode.INVALID_INPUT.name(),
                        "Validation failed",
                        request.getRequestURI(),
                        traceId,
                        errors);
        return ResponseEntity.badRequest().body(body);
    }

    /** Translates JSON parse and deserialization errors into HTTP 400. */
    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<ApiErrorResponse> handleMessageNotReadable(
            HttpMessageNotReadableException ex, HttpServletRequest request) {
        String traceId = resolveTraceId(request);
        log.warn(
                "Malformed JSON payload on {} [traceId={}]: {}",
                request.getRequestURI(),
                traceId,
                ex.getMessage());

        ApiErrorResponse body =
                ApiErrorResponse.of(
                        HttpStatus.BAD_REQUEST.value(),
                        ErrorCode.INVALID_INPUT.name(),
                        "Malformed or unreadable JSON request body",
                        request.getRequestURI(),
                        traceId);
        return ResponseEntity.badRequest().body(body);
    }

    /** Translates domain-specific business exceptions. */
    @ExceptionHandler(BusinessException.class)
    public ResponseEntity<ApiErrorResponse> handleBusinessException(
            BusinessException ex, HttpServletRequest request) {
        String traceId = resolveTraceId(request);
        ErrorCode errorCode = ex.getErrorCode();
        log.warn(
                "Business exception on {} [code={}, traceId={}]: {}",
                request.getRequestURI(),
                errorCode,
                traceId,
                ex.getMessage());

        ApiErrorResponse body =
                ApiErrorResponse.of(
                        errorCode.getHttpStatus(),
                        errorCode.name(),
                        ex.getMessage(),
                        request.getRequestURI(),
                        traceId);
        return ResponseEntity.status(errorCode.getHttpStatus()).body(body);
    }

    /** Translates illegal argument exceptions into HTTP 400. */
    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<ApiErrorResponse> handleIllegalArgument(
            IllegalArgumentException ex, HttpServletRequest request) {
        String traceId = resolveTraceId(request);
        log.warn(
                "Illegal argument on {} [traceId={}]: {}",
                request.getRequestURI(),
                traceId,
                ex.getMessage());

        ApiErrorResponse body =
                ApiErrorResponse.of(
                        HttpStatus.BAD_REQUEST.value(),
                        ErrorCode.INVALID_INPUT.name(),
                        ex.getMessage(),
                        request.getRequestURI(),
                        traceId);
        return ResponseEntity.badRequest().body(body);
    }

    /** Translates database constraint integrity violations. */
    @ExceptionHandler(DataIntegrityViolationException.class)
    public ResponseEntity<ApiErrorResponse> handleDataIntegrityViolation(
            DataIntegrityViolationException ex, HttpServletRequest request) {
        String traceId = resolveTraceId(request);
        log.warn(
                "Data integrity violation on {} [traceId={}]: {}",
                request.getRequestURI(),
                traceId,
                ex.getMessage());

        ApiErrorResponse body =
                ApiErrorResponse.of(
                        HttpStatus.CONFLICT.value(),
                        ErrorCode.DUPLICATE_RESOURCE.name(),
                        "Data integrity constraint violation",
                        request.getRequestURI(),
                        traceId);
        return ResponseEntity.status(HttpStatus.CONFLICT).body(body);
    }

    /** Fallback handler for unhandled runtime exceptions. */
    @ExceptionHandler(Exception.class)
    public ResponseEntity<ApiErrorResponse> handleGeneralException(
            Exception ex, HttpServletRequest request) {
        String traceId = resolveTraceId(request);
        log.error(
                "Unhandled internal server error on {} [traceId={}]",
                request.getRequestURI(),
                traceId,
                ex);

        ApiErrorResponse body =
                ApiErrorResponse.of(
                        HttpStatus.INTERNAL_SERVER_ERROR.value(),
                        ErrorCode.INTERNAL_SERVER_ERROR.name(),
                        ErrorCode.INTERNAL_SERVER_ERROR.getDefaultMessage(),
                        request.getRequestURI(),
                        traceId);
        return ResponseEntity.internalServerError().body(body);
    }

    private String resolveTraceId(HttpServletRequest request) {
        String incomingTrace = request.getHeader(HeaderConstants.X_TRACE_ID);
        if (incomingTrace != null && !incomingTrace.isBlank()) {
            String trimmed = incomingTrace.trim();
            if (SAFE_TRACE_ID_PATTERN.matcher(trimmed).matches()) {
                return trimmed;
            }
        }
        Tracer tracer = tracerProvider.getIfAvailable();
        if (tracer != null) {
            Span currentSpan = tracer.currentSpan();
            if (currentSpan != null) {
                return currentSpan.context().traceId();
            }
        }
        return UUID.randomUUID().toString().replace("-", "");
    }
}
