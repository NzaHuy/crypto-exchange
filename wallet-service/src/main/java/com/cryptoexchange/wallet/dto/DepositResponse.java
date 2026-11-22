package com.cryptoexchange.wallet.dto;

/**
 * Envelope record wrapping the created transaction record for deposit operations.
 *
 * @param transaction created or existing transaction details
 */
public record DepositResponse(TransactionResponse transaction) {}
