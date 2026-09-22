package com.cryptoexchange.common.response;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * Metadata for cursor-based pagination.
 *
 * @param nextCursor opaque base64-encoded token for requesting the subsequent page; null if no more
 * @param hasMore true if additional records exist after this page
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record PaginationMeta(String nextCursor, boolean hasMore) {}
