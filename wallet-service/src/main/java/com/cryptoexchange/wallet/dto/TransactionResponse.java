package com.cryptoexchange.wallet.dto;

import com.cryptoexchange.wallet.domain.Transaction;
import com.fasterxml.jackson.annotation.JsonFormat;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Objects;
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
        Instant updatedAt) {

    /**
     * Factory method creating a {@link TransactionResponse} DTO from a domain {@link Transaction}.
     *
     * @param transaction domain transaction entity
     * @return transaction response DTO
     */
    public static TransactionResponse from(Transaction transaction) {
        Objects.requireNonNull(transaction, "transaction must not be null");
        return new TransactionResponse(
                transaction.id(),
                transaction.userId(),
                transaction.type().name(),
                transaction.asset(),
                transaction.amount(),
                transaction.fee(),
                transaction.status().name(),
                transaction.txHash(),
                transaction.createdAt(),
                transaction.updatedAt());
    }
}
