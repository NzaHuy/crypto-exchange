package com.cryptoexchange.wallet.domain;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * Immutable financial journal entry recording an append-only balance mutation.
 *
 * @param id primary key identifier (UUID v7)
 * @param userId owner user identifier
 * @param asset asset currency code
 * @param entryType ledger entry classification (e.g. DEPOSIT, WITHDRAWAL)
 * @param amount positive transaction magnitude
 * @param direction financial flow direction (CREDIT or DEBIT)
 * @param balanceAfter available balance snapshot immediately following the entry
 * @param lockedAfter locked balance snapshot immediately following the entry
 * @param sourceType originating entity classification (e.g. TRANSACTION, ORDER)
 * @param sourceId originating entity identifier for full 1-to-1 audit trail
 * @param description optional human-readable operational description
 * @param createdAt creation timestamp
 */
public record LedgerEntry(
        UUID id,
        UUID userId,
        String asset,
        String entryType,
        BigDecimal amount,
        String direction,
        BigDecimal balanceAfter,
        BigDecimal lockedAfter,
        String sourceType,
        String sourceId,
        String description,
        Instant createdAt) {}
