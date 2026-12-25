package com.cryptoexchange.common.event;

import com.cryptoexchange.common.enums.BalanceUpdateReason;
import com.cryptoexchange.common.model.Asset;
import com.fasterxml.jackson.annotation.JsonFormat;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Authoritative post-commit event emitted when one or more balances belonging to a user change
 * within a single wallet database transaction.
 *
 * @param eventId unique event identifier
 * @param timestamp event occurrence instant in UTC
 * @param traceId distributed trace identifier, or null if unassigned
 * @param userId owner of the updated balances
 * @param reason business cause of the balance mutation
 * @param referenceId optional originating identifier (tradeId, orderId, or transactionId)
 * @param balances immutable list of affected asset balance snapshots after commit
 */
public record BalanceUpdatedEvent(
        @NotNull UUID eventId,
        @NotNull Instant timestamp,
        String traceId,
        @NotNull UUID userId,
        @NotNull BalanceUpdateReason reason,
        String referenceId,
        @NotNull List<@Valid BalanceSnapshot> balances)
        implements DomainEvent {

    /** Compact constructor enforcing event and snapshot invariants. */
    public BalanceUpdatedEvent {
        Objects.requireNonNull(eventId, "eventId must not be null");
        Objects.requireNonNull(timestamp, "timestamp must not be null");
        Objects.requireNonNull(userId, "userId must not be null");
        Objects.requireNonNull(reason, "reason must not be null");
        Objects.requireNonNull(balances, "balances must not be null");
        if (balances.isEmpty()) {
            throw new IllegalArgumentException("balances must not be empty");
        }
        balances = List.copyOf(balances);
    }

    /**
     * Authoritative balance snapshot for a single asset after a committed mutation.
     *
     * @param asset normalized asset code (e.g. BTC, USDT)
     * @param available free balance available for trading or withdrawal
     * @param locked balance reserved for open orders
     * @param total sum of available and locked balances
     */
    public record BalanceSnapshot(
            @NotNull @Valid Asset asset,
            @NotNull @PositiveOrZero @JsonFormat(shape = JsonFormat.Shape.STRING)
                    BigDecimal available,
            @NotNull @PositiveOrZero @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal locked,
            @NotNull @PositiveOrZero @JsonFormat(shape = JsonFormat.Shape.STRING)
                    BigDecimal total) {

        /** Compact constructor enforcing non-null and non-negative balance invariants. */
        public BalanceSnapshot {
            Objects.requireNonNull(asset, "asset must not be null");
            Objects.requireNonNull(available, "available must not be null");
            Objects.requireNonNull(locked, "locked must not be null");
            Objects.requireNonNull(total, "total must not be null");
            if (available.signum() < 0) {
                throw new IllegalArgumentException("available must not be negative");
            }
            if (locked.signum() < 0) {
                throw new IllegalArgumentException("locked must not be negative");
            }
            if (total.signum() < 0) {
                throw new IllegalArgumentException("total must not be negative");
            }
        }

        /**
         * Creates a snapshot from an asset code and post-commit balances, computing {@code total}.
         *
         * @param asset asset code string
         * @param available free balance
         * @param locked reserved balance
         * @return validated snapshot with {@code total = available + locked}
         */
        public static BalanceSnapshot of(String asset, BigDecimal available, BigDecimal locked) {
            Objects.requireNonNull(available, "available must not be null");
            Objects.requireNonNull(locked, "locked must not be null");
            return new BalanceSnapshot(Asset.of(asset), available, locked, available.add(locked));
        }
    }
}
