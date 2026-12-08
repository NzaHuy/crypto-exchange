package com.cryptoexchange.wallet.dto;

/**
 * Internal business result from withdrawal operation, encapsulating the transaction response and
 * whether it was newly created or retrieved via idempotent replay.
 *
 * @param transaction transaction response details
 * @param newlyCreated true if a new transaction was created; false if returned idempotently
 */
public record WithdrawResult(TransactionResponse transaction, boolean newlyCreated) {}
