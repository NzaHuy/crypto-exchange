package com.cryptoexchange.common.response;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * Standardized success response envelope for all REST API endpoints.
 *
 * @param <T> data payload type
 * @param data main response payload
 * @param pagination optional pagination metadata for list endpoints
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record ApiResponse<T>(T data, PaginationMeta pagination) {

    /**
     * Constructs a standard success response containing a payload without pagination.
     *
     * @param <T> data payload type
     * @param data response object
     * @return wrapped ApiResponse
     */
    public static <T> ApiResponse<T> ok(T data) {
        return new ApiResponse<>(data, null);
    }

    /**
     * Constructs a paginated success response containing a list payload and pagination cursor
     * metadata.
     *
     * @param <T> data payload type
     * @param data list of items
     * @param pagination cursor metadata
     * @return wrapped ApiResponse with pagination
     */
    public static <T> ApiResponse<T> ok(T data, PaginationMeta pagination) {
        return new ApiResponse<>(data, pagination);
    }
}
