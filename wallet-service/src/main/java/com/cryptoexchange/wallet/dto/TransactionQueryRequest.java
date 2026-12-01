package com.cryptoexchange.wallet.dto;

/**
 * Encapsulates client query parameters for cursor-paginated transaction history.
 *
 * @param cursor optional opaque base64-encoded cursor token from previous page
 * @param limit optional page size limit (1 to 100, default 50)
 * @param type optional transaction type filter (e.g. DEPOSIT, WITHDRAWAL)
 * @param asset optional cryptocurrency asset filter (e.g. BTC, USDT)
 */
public record TransactionQueryRequest(String cursor, Integer limit, String type, String asset) {}
