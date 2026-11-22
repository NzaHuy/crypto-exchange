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
 * @param entryType ledger entry classification
 * @param amount positive transaction magnitude
 * @param direction financial flow direction (CREDIT or DEBIT)
 * @param balanceAfter available balance snapshot immediately following the entry
 * @param lockedAfter locked balance snapshot immediately following the entry
 * @param sourceType originating entity classification
 * @param sourceId originating entity identifier for full 1-to-1 audit trail
 * @param description optional human-readable operational description
 * @param createdAt creation timestamp
 */
public record LedgerEntry(
        UUID id,
        UUID userId,
        String asset,
        LedgerEntryType entryType,
        BigDecimal amount,
        LedgerDirection direction,
        BigDecimal balanceAfter,
        BigDecimal lockedAfter,
        LedgerSourceType sourceType,
        String sourceId,
        String description,
        Instant createdAt) {}
