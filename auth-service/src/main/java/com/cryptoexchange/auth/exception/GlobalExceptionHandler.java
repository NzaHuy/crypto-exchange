package com.cryptoexchange.auth.exception;

import com.cryptoexchange.auth.security.TraceIdResolver;
import com.cryptoexchange.common.enums.ErrorCode;
import com.cryptoexchange.common.exception.BusinessException;
import com.cryptoexchange.common.exception.DuplicateResourceException;
import com.cryptoexchange.common.response.ApiErrorResponse;
import com.cryptoexchange.common.response.ValidationError;
import com.cryptoexchange.common.util.SensitiveFieldMasker;
import io.micrometer.tracing.Tracer;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.ConstraintViolationException;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.access.AccessDeniedException;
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
 * Global exception handler translating application errors into standardized RFC 7807 problem
 * details.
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

    /** Translates bean validation failures into HTTP 400 with masked sensitive credentials. */
    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ApiErrorResponse> handleValidationException(
            MethodArgumentNotValidException ex, HttpServletRequest request) {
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
                errors);
    }

    /** Translates method-level constraint violations into HTTP 400 with masked credentials. */
    @ExceptionHandler(ConstraintViolationException.class)
    public ResponseEntity<ApiErrorResponse> handleConstraintViolation(
            ConstraintViolationException ex, HttpServletRequest request) {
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
                errors);
    }

    /** Translates missing required query parameters into HTTP 400. */
    @ExceptionHandler(MissingServletRequestParameterException.class)
    public ResponseEntity<ApiErrorResponse> handleMissingParameter(
            MissingServletRequestParameterException ex, HttpServletRequest request) {
        String message =
                "Required query parameter '%s' is missing".formatted(ex.getParameterName());
        return buildErrorResponse(
                HttpStatus.BAD_REQUEST, ErrorCode.INVALID_INPUT, message, request, List.of());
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

    /** Translates illegal argument exceptions into HTTP 400. */
    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<ApiErrorResponse> handleIllegalArgument(
            IllegalArgumentException ex, HttpServletRequest request) {
        return buildErrorResponse(
                HttpStatus.BAD_REQUEST,
                ErrorCode.INVALID_INPUT,
                ex.getMessage(),
                request,
                List.of());
    }

    /** Translates method-level access denials into HTTP 403. */
    @ExceptionHandler(AccessDeniedException.class)
    public ResponseEntity<ApiErrorResponse> handleAccessDenied(
            AccessDeniedException ex, HttpServletRequest request) {
        return buildErrorResponse(
                HttpStatus.FORBIDDEN,
                ErrorCode.FORBIDDEN,
                ErrorCode.FORBIDDEN.getDefaultMessage(),
                request,
                List.of());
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
                ErrorCode code = ErrorCode.USER_ALREADY_EXISTS;
                if (message.contains("users_email_key")) {
                    conflictMessage = "User with this email already exists";
                } else if (message.contains("idx_users_username_lower")
                        || message.contains("users_username_key")) {
                    conflictMessage = "User with this username already exists";
                } else if (!message.contains("users")) {
                    code = ErrorCode.DUPLICATE_RESOURCE;
                    conflictMessage = ErrorCode.DUPLICATE_RESOURCE.getDefaultMessage();
                }
                return buildErrorResponse(
                        HttpStatus.CONFLICT, code, conflictMessage, request, List.of());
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
        String traceId = TraceIdResolver.resolveTraceId(request, tracerProvider);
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
                List.of());
    }

    private ResponseEntity<ApiErrorResponse> buildErrorResponse(
            HttpStatus status,
            ErrorCode errorCode,
            String message,
            HttpServletRequest request,
            List<ValidationError> errors) {
        String traceId = TraceIdResolver.resolveTraceId(request, tracerProvider);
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
}
