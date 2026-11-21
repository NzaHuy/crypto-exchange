package com.cryptoexchange.wallet.dto;

import com.fasterxml.jackson.annotation.JsonFormat;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * Public response representation of a financial deposit or withdrawal transaction.
 *
 * @param id transaction unique identifier (UUID v7)
 * @param userId owner user identifier
 * @param type transaction type (e.g. DEPOSIT, WITHDRAWAL)
 * @param asset asset currency code
 * @param amount transaction amount formatted as string to prevent precision loss
 * @param fee transaction fee formatted as string
 * @param status processing status (e.g. COMPLETED, PENDING, FAILED)
 * @param txHash external transaction hash or client reference
 * @param createdAt timestamp when the transaction was created
 * @param updatedAt timestamp when the transaction was last updated
 */
public record TransactionResponse(
        UUID id,
        UUID userId,
        String type,
        String asset,
        @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal amount,
        @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal fee,
        String status,
        String txHash,
        Instant createdAt,
        Instant updatedAt) {}
