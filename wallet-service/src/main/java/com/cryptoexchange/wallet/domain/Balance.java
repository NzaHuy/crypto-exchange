package com.cryptoexchange.wallet.domain;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * Domain entity record representing a user's wallet balance for a specific asset.
 *
 * @param id primary key identifier (UUID v7)
 * @param userId owner user identifier
 * @param asset asset currency code
 * @param available available funds free to trade or withdraw
 * @param locked reserved funds held for open orders
 * @param version optimistic locking version counter
 * @param createdAt creation timestamp
 * @param updatedAt last update timestamp
 */
public record Balance(
        UUID id,
        UUID userId,
        String asset,
        BigDecimal available,
        BigDecimal locked,
        long version,
        Instant createdAt,
        Instant updatedAt) {}
