package com.cryptoexchange.wallet.dto;

/**
 * Envelope record wrapping the created or replayed transaction record for withdrawal operations.
 *
 * @param transaction created or existing transaction details
 */
public record WithdrawResponse(TransactionResponse transaction) {}
