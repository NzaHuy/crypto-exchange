package com.cryptoexchange.wallet.domain;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * Domain entity record representing a user-facing financial transaction.
 *
 * @param id primary key identifier (UUID v7)
 * @param userId owner user identifier
 * @param type transaction classification (e.g. DEPOSIT, WITHDRAWAL)
 * @param asset asset currency code
 * @param amount positive transaction quantity
 * @param fee transaction fee deducted
 * @param status transaction lifecycle status (e.g. COMPLETED, PENDING, FAILED, CANCELLED)
 * @param txHash optional external blockchain hash or client reference
 * @param createdAt creation timestamp
 * @param updatedAt last update timestamp
 */
public record Transaction(
        UUID id,
        UUID userId,
        String type,
        String asset,
        BigDecimal amount,
        BigDecimal fee,
        String status,
        String txHash,
        Instant createdAt,
        Instant updatedAt) {}
