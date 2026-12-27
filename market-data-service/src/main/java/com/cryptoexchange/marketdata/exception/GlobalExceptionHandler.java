package com.cryptoexchange.marketdata.exception;

import com.cryptoexchange.common.constant.HeaderConstants;
import com.cryptoexchange.common.enums.ErrorCode;
import com.cryptoexchange.common.exception.BusinessException;
import com.cryptoexchange.common.response.ApiErrorResponse;
import com.cryptoexchange.common.response.ValidationError;
import com.cryptoexchange.common.util.SensitiveFieldMasker;
import com.cryptoexchange.common.util.TraceIdUtils;
import io.micrometer.tracing.Span;
import io.micrometer.tracing.Tracer;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.ConstraintViolationException;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.validation.FieldError;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.servlet.NoHandlerFoundException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

/**
 * Global exception handler translating market data controller errors into standardized RFC 7807
 * problem details envelopes.
 */
@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);
    private static final String SQLSTATE_UNIQUE_VIOLATION = "23505";
    private static final String SQLSTATE_NOT_NULL_VIOLATION = "23502";
    private static final String SQLSTATE_CHECK_VIOLATION = "23514";

    private final ObjectProvider<Tracer> tracerProvider;

    public GlobalExceptionHandler(ObjectProvider<Tracer> tracerProvider) {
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

    /** Translates unreadable HTTP message bodies into HTTP 400. */
    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<ApiErrorResponse> handleUnreadableMessage(
            HttpMessageNotReadableException ex, HttpServletRequest request) {
        return buildInvalidInputResponse("Malformed or unreadable request body", request);
    }

    /** Translates bean validation failures into HTTP 400 with masked sensitive credentials. */
    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ApiErrorResponse> handleValidationException(
            MethodArgumentNotValidException ex, HttpServletRequest request) {
        String traceId = resolveTraceId(request);
        List<ValidationError> errors = new ArrayList<>();
        for (FieldError fieldError : ex.getBindingResult().getFieldErrors()) {
            Object rejectedValue =
                    SensitiveFieldMasker.maskIfSensitive(
                            fieldError.getField(), fieldError.getRejectedValue());
            errors.add(
                    new ValidationError(
                            fieldError.getField(), fieldError.getDefaultMessage(), rejectedValue));
        }

        return buildErrorResponse(
                HttpStatus.BAD_REQUEST,
                ErrorCode.INVALID_INPUT,
                "Validation failed",
                request,
                traceId,
                errors);
    }

    /** Translates method-level constraint violations into HTTP 400 with masked credentials. */
    @ExceptionHandler(ConstraintViolationException.class)
    public ResponseEntity<ApiErrorResponse> handleConstraintViolation(
            ConstraintViolationException ex, HttpServletRequest request) {
        String traceId = resolveTraceId(request);
        List<ValidationError> errors = new ArrayList<>();
        for (ConstraintViolation<?> violation : ex.getConstraintViolations()) {
            String field = violation.getPropertyPath().toString();
            int lastDot = field.lastIndexOf('.');
            if (lastDot >= 0 && lastDot + 1 < field.length()) {
                field = field.substring(lastDot + 1);
            }
            Object rejectedValue =
                    SensitiveFieldMasker.maskIfSensitive(field, violation.getInvalidValue());
            errors.add(new ValidationError(field, violation.getMessage(), rejectedValue));
        }

        return buildErrorResponse(
                HttpStatus.BAD_REQUEST,
                ErrorCode.INVALID_INPUT,
                "Validation failed",
                request,
                traceId,
                errors);
    }

    /** Translates unknown routes and missing static resources into HTTP 404. */
    @ExceptionHandler({NoResourceFoundException.class, NoHandlerFoundException.class})
    public ResponseEntity<ApiErrorResponse> handleNotFound(
            Exception ex, HttpServletRequest request) {
        return buildErrorResponse(
                HttpStatus.NOT_FOUND,
                ErrorCode.RESOURCE_NOT_FOUND,
                ErrorCode.RESOURCE_NOT_FOUND.getDefaultMessage(),
                request,
                resolveTraceId(request),
                List.of());
    }

    /** Translates unsupported HTTP methods into HTTP 405. */
    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    public ResponseEntity<ApiErrorResponse> handleMethodNotSupported(
            HttpRequestMethodNotSupportedException ex, HttpServletRequest request) {
        return buildErrorResponse(
                HttpStatus.METHOD_NOT_ALLOWED,
                ErrorCode.METHOD_NOT_ALLOWED,
                ErrorCode.METHOD_NOT_ALLOWED.getDefaultMessage(),
                request,
                resolveTraceId(request),
                List.of());
    }

    /** Translates unsupported request media types into HTTP 415. */
    @ExceptionHandler(HttpMediaTypeNotSupportedException.class)
    public ResponseEntity<ApiErrorResponse> handleMediaTypeNotSupported(
            HttpMediaTypeNotSupportedException ex, HttpServletRequest request) {
        return buildErrorResponse(
                HttpStatus.UNSUPPORTED_MEDIA_TYPE,
                ErrorCode.UNSUPPORTED_MEDIA_TYPE,
                ErrorCode.UNSUPPORTED_MEDIA_TYPE.getDefaultMessage(),
                request,
                resolveTraceId(request),
                List.of());
    }

    /**
     * Translates database constraint integrity violations, mapping unique violations to HTTP 409
     * and check/not-null constraint violations to HTTP 400.
     */
    @ExceptionHandler(DataIntegrityViolationException.class)
    public ResponseEntity<ApiErrorResponse> handleDataIntegrityViolation(
            DataIntegrityViolationException ex, HttpServletRequest request) {
        Throwable rootCause = ex.getMostSpecificCause();
        if (rootCause instanceof SQLException sqlEx) {
            String sqlState = sqlEx.getSQLState();
            if (SQLSTATE_UNIQUE_VIOLATION.equals(sqlState)) {
                return buildErrorResponse(
                        HttpStatus.CONFLICT,
                        ErrorCode.DUPLICATE_RESOURCE,
                        ErrorCode.DUPLICATE_RESOURCE.getDefaultMessage(),
                        request,
                        resolveTraceId(request),
                        List.of());
            }
            if (SQLSTATE_CHECK_VIOLATION.equals(sqlState)
                    || SQLSTATE_NOT_NULL_VIOLATION.equals(sqlState)) {
                return buildErrorResponse(
                        HttpStatus.BAD_REQUEST,
                        ErrorCode.INVALID_INPUT,
                        "Database constraint violation",
                        request,
                        resolveTraceId(request),
                        List.of());
            }
        }

        String traceId = resolveTraceId(request);
        log.error(
                "Unhandled data integrity violation on {} [traceId={}]",
                request.getRequestURI(),
                traceId,
                ex);
        return buildErrorResponse(
                HttpStatus.INTERNAL_SERVER_ERROR,
                ErrorCode.INTERNAL_SERVER_ERROR,
                "A data integrity error occurred",
                request,
                traceId,
                List.of());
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
                ErrorCode.INTERNAL_SERVER_ERROR.getDefaultMessage(),
                request,
                traceId,
                List.of());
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

    private ResponseEntity<ApiErrorResponse> buildErrorResponse(
            HttpStatus status,
            ErrorCode errorCode,
            String message,
            HttpServletRequest request,
            String traceId,
            List<ValidationError> errors) {
        String resolvedMessage =
                (message != null && !message.isBlank()) ? message : errorCode.getDefaultMessage();
        ApiErrorResponse body =
                ApiErrorResponse.of(
                        status.value(),
                        errorCode.name(),
                        resolvedMessage,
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
        String resolved = TraceIdUtils.sanitize(request.getHeader(HeaderConstants.X_TRACE_ID));
        if (resolved == null) {
            resolved = extractSpanTraceId();
        }
        if (resolved == null) {
            resolved =
                    TraceIdUtils.extractFromTraceparent(
                            request.getHeader(HeaderConstants.TRACEPARENT));
        }
        if (resolved == null) {
            resolved = TraceIdUtils.randomTraceId();
        }
        request.setAttribute(HeaderConstants.X_TRACE_ID, resolved);
        return resolved;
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
