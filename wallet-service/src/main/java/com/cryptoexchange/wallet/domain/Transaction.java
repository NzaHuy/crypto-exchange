package com.cryptoexchange.wallet.domain;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * Domain entity record representing a user-facing financial transaction.
 *
 * @param id primary key identifier (UUID v7)
 * @param userId owner user identifier
 * @param type transaction classification
 * @param asset asset currency code
 * @param amount positive transaction quantity
 * @param fee transaction fee deducted
 * @param status transaction lifecycle status
 * @param txHash optional external blockchain hash or client reference
 * @param idempotencyKey optional per-user client idempotency key
 * @param createdAt creation timestamp
 * @param updatedAt last update timestamp
 */
public record Transaction(
        UUID id,
        UUID userId,
        TransactionType type,
        String asset,
        BigDecimal amount,
        BigDecimal fee,
        TransactionStatus status,
        String txHash,
        String idempotencyKey,
        Instant createdAt,
        Instant updatedAt) {

    /** Convenience constructor when no idempotencyKey is present. */
    public Transaction(
            UUID id,
            UUID userId,
            TransactionType type,
            String asset,
            BigDecimal amount,
            BigDecimal fee,
            TransactionStatus status,
            String txHash,
            Instant createdAt,
            Instant updatedAt) {
        this(id, userId, type, asset, amount, fee, status, txHash, null, createdAt, updatedAt);
    }
}
