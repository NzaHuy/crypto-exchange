package com.cryptoexchange.auth.exception;

import com.cryptoexchange.common.constant.HeaderConstants;
import com.cryptoexchange.common.enums.ErrorCode;
import com.cryptoexchange.common.exception.BusinessException;
import com.cryptoexchange.common.exception.DuplicateResourceException;
import com.cryptoexchange.common.response.ApiErrorResponse;
import com.cryptoexchange.common.response.ValidationError;
import io.micrometer.tracing.Tracer;
import jakarta.servlet.http.HttpServletRequest;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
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
    private static final String SENSITIVE_MASK = "[PROTECTED]";
    private static final String SQLSTATE_UNIQUE_VIOLATION = "23505";
    private static final String SQLSTATE_NOT_NULL_VIOLATION = "23502";
    private static final String SQLSTATE_CHECK_VIOLATION = "23514";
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
                || lower.contains("totp")
                || lower.contains("backupcode")
                || lower.contains("backup_code");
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

    /** Translates duplicate resource exceptions into HTTP 409. */
    @ExceptionHandler(DuplicateResourceException.class)
    public ResponseEntity<ApiErrorResponse> handleDuplicateResource(
            DuplicateResourceException ex, HttpServletRequest request) {
        return buildErrorResponse(
                HttpStatus.CONFLICT, ex.getErrorCode(), ex.getMessage(), request, List.of());
    }

    /**
     * Translates database integrity violations, accurately mapping unique violations to HTTP 409
     * and check/not-null constraint violations to HTTP 400.
     */
    @ExceptionHandler(DataIntegrityViolationException.class)
    public ResponseEntity<ApiErrorResponse> handleDataIntegrityViolation(
            DataIntegrityViolationException ex, HttpServletRequest request) {
        Throwable rootCause = ex.getMostSpecificCause();
        if (rootCause instanceof SQLException sqlEx) {
            String sqlState = sqlEx.getSQLState();
            if (SQLSTATE_UNIQUE_VIOLATION.equals(sqlState)) {
                String message =
                        sqlEx.getMessage() != null
                                ? sqlEx.getMessage().toLowerCase(Locale.ROOT)
                                : "";
                String conflictMessage = "User with this email or username already exists";
                if (message.contains("users_email_key")) {
                    conflictMessage = "User with this email already exists";
                } else if (message.contains("idx_users_username_lower")
                        || message.contains("users_username_key")) {
                    conflictMessage = "User with this username already exists";
                }
                return buildErrorResponse(
                        HttpStatus.CONFLICT,
                        ErrorCode.USER_ALREADY_EXISTS,
                        conflictMessage,
                        request,
                        List.of());
            }
            if (SQLSTATE_CHECK_VIOLATION.equals(sqlState)
                    || SQLSTATE_NOT_NULL_VIOLATION.equals(sqlState)) {
                return buildErrorResponse(
                        HttpStatus.BAD_REQUEST,
                        ErrorCode.INVALID_INPUT,
                        "Database constraint violation",
                        request,
                        List.of());
            }
        }

        log.error("Unhandled data integrity violation on request {}", request.getRequestURI(), ex);
        return buildErrorResponse(
                HttpStatus.INTERNAL_SERVER_ERROR,
                ErrorCode.INTERNAL_SERVER_ERROR,
                "A data integrity error occurred",
                request,
                List.of());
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
                List.of());
    }

    private ResponseEntity<ApiErrorResponse> buildErrorResponse(
            HttpStatus status,
            ErrorCode errorCode,
            String message,
            HttpServletRequest request,
            List<ValidationError> errors) {
        String traceId = resolveTraceId(request);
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
        String incomingTrace = request.getHeader(HeaderConstants.X_TRACE_ID);
        if (incomingTrace != null && !incomingTrace.isBlank()) {
            String trimmed = incomingTrace.trim();
            if (SAFE_TRACE_ID_PATTERN.matcher(trimmed).matches()) {
                return trimmed;
            }
        }
        String spanTraceId = extractSpanTraceId();
        if (spanTraceId != null) {
            return spanTraceId;
        }
        String traceparent = request.getHeader(HeaderConstants.TRACEPARENT);
        if (traceparent != null && traceparent.startsWith("00-") && traceparent.length() >= 35) {
            return traceparent.substring(3, 35);
        }
        return UUID.randomUUID().toString().replace("-", "");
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
