package com.cryptoexchange.wallet.dto;

import com.cryptoexchange.common.response.PaginationMeta;
import java.util.List;

/**
 * Internal carrier record holding paginated transaction items and cursor metadata.
 *
 * @param items list of transaction response records for current page
 * @param pagination cursor metadata
 */
public record PaginatedTransactionsResponse(
        List<TransactionResponse> items, PaginationMeta pagination) {

    public PaginatedTransactionsResponse {
        items = items == null ? List.of() : List.copyOf(items);
    }

    @Override
    public List<TransactionResponse> items() {
        return items == null ? List.of() : List.copyOf(items);
    }
}
