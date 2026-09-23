package com.cryptoexchange.common.response;

import com.cryptoexchange.common.enums.ErrorCode;
import com.fasterxml.jackson.annotation.JsonFormat;
import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.Instant;
import java.util.List;

/**
 * Standardized RFC 7807 problem details error envelope returned on HTTP 4xx and 5xx responses.
 *
 * @param status HTTP status code (e.g. 400, 404, 500)
 * @param code machine-readable domain error code (e.g. INSUFFICIENT_BALANCE)
 * @param message human-readable explanation of the error
 * @param timestamp UTC timestamp when the error occurred (epoch milliseconds)
 * @param path request URI path that produced the error
 * @param traceId distributed tracing correlation identifier
 * @param errors list of specific field validation errors, if applicable
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record ApiErrorResponse(
        int status,
        String code,
        String message,
        @JsonFormat(shape = JsonFormat.Shape.NUMBER_INT) Instant timestamp,
        String path,
        String traceId,
        @JsonInclude(JsonInclude.Include.NON_EMPTY) List<ValidationError> errors) {

    /** Compact constructor ensuring defensive immutability for the errors list. */
    public ApiErrorResponse {
        errors = (errors == null) ? List.of() : List.copyOf(errors);
    }

    /**
     * Factory method for creating an error response without field validation errors.
     *
     * @param status HTTP status code
     * @param code error code string
     * @param message description
     * @param path request path
     * @param traceId trace correlation ID
     * @return constructed ApiErrorResponse
     */
    public static ApiErrorResponse of(
            int status, String code, String message, String path, String traceId) {
        return new ApiErrorResponse(status, code, message, Instant.now(), path, traceId, List.of());
    }

    /**
     * Factory method for creating an error response with field validation errors.
     *
     * @param status HTTP status code
     * @param code error code string
     * @param message description
     * @param path request path
     * @param traceId trace correlation ID
     * @param errors list of validation errors
     * @return constructed ApiErrorResponse
     */
    public static ApiErrorResponse of(
            int status,
            String code,
            String message,
            String path,
            String traceId,
            List<ValidationError> errors) {
        return new ApiErrorResponse(status, code, message, Instant.now(), path, traceId, errors);
    }

    /**
     * Factory method for creating an error response from an ErrorCode enum.
     *
     * @param errorCode domain error code
     * @param message custom message override, or null to use defaultMessage
     * @param path request path
     * @param traceId trace correlation ID
     * @return constructed ApiErrorResponse
     */
    public static ApiErrorResponse of(
            ErrorCode errorCode, String message, String path, String traceId) {
        String msg =
                (message != null && !message.isBlank()) ? message : errorCode.getDefaultMessage();
        return new ApiErrorResponse(
                errorCode.getHttpStatus(),
                errorCode.name(),
                msg,
                Instant.now(),
                path,
                traceId,
                List.of());
    }
}
