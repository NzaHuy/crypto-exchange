package com.cryptoexchange.wallet.service;

import static com.cryptoexchange.wallet.domain.LedgerDirection.CREDIT;
import static com.cryptoexchange.wallet.domain.LedgerDirection.DEBIT;
import static com.cryptoexchange.wallet.domain.LedgerEntryType.FEE_CREDIT;
import static com.cryptoexchange.wallet.domain.LedgerEntryType.FEE_DEBIT;
import static com.cryptoexchange.wallet.domain.LedgerEntryType.HOLD_CONSUME;
import static com.cryptoexchange.wallet.domain.LedgerEntryType.HOLD_RELEASE;
import static com.cryptoexchange.wallet.domain.LedgerEntryType.TRADE_CREDIT;
import static java.math.BigDecimal.ZERO;

import com.cryptoexchange.common.enums.BalanceUpdateReason;
import com.cryptoexchange.common.enums.OrderSide;
import com.cryptoexchange.common.enums.OrderStatus;
import com.cryptoexchange.common.event.OrderCancelledEvent;
import com.cryptoexchange.common.event.OrderExpiredEvent;
import com.cryptoexchange.common.event.OrderRejectedEvent;
import com.cryptoexchange.common.event.OrderTerminationEvent;
import com.cryptoexchange.common.event.TradeExecutedEvent;
import com.cryptoexchange.common.event.TradeParticipant;
import com.cryptoexchange.common.model.Symbol;
import com.cryptoexchange.common.util.FixedPoint;
import com.cryptoexchange.wallet.domain.Balance;
import com.cryptoexchange.wallet.domain.BalanceAccount;
import com.cryptoexchange.wallet.domain.LedgerDirection;
import com.cryptoexchange.wallet.domain.LedgerEntry;
import com.cryptoexchange.wallet.domain.LedgerEntryType;
import com.cryptoexchange.wallet.domain.LedgerSourceType;
import com.cryptoexchange.wallet.domain.OrderSettlement;
import com.cryptoexchange.wallet.kafka.BalanceEventPublisher;
import com.cryptoexchange.wallet.repository.WalletRepository;
import com.github.f4b6a3.uuid.UuidCreator;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Posts trade and order termination movements atomically to the wallet journal. */
@Service
public class SettlementService {

    public static final String CONSUMER_GROUP = "wallet-settlement";

    private static final BigDecimal MIN_UNIT = BigDecimal.ONE.movePointLeft(FixedPoint.PRECISION);
    private static final UUID TREASURY_USER_ID = new UUID(0, 0);
    private static final Comparator<BalanceAccount> ACCOUNT_KEY_ORDER =
            Comparator.comparing(BalanceAccount::userId).thenComparing(BalanceAccount::asset);

    private final WalletRepository repository;
    private final BalanceEventPublisher balanceEventPublisher;

    public SettlementService(
            WalletRepository repository, BalanceEventPublisher balanceEventPublisher) {
        this.repository = repository;
        this.balanceEventPublisher = balanceEventPublisher;
    }

    @Transactional
    public void settle(TradeExecutedEvent trade) {
        if (!repository.claimEvent(trade.eventId(), CONSUMER_GROUP)) {
            return;
        }

        TradeParticipant buyer = trade.buyer();
        TradeParticipant seller = trade.seller();
        Symbol symbol = trade.symbol();
        FundedOrder buyOrder = fundedOrder(buyer.orderId(), buyer.userId(), buyer.side(), symbol);
        FundedOrder sellOrder =
                fundedOrder(seller.orderId(), seller.userId(), seller.side(), symbol);
        BalanceAccount buyerReceive = new BalanceAccount(buyer.userId(), symbol.baseAsset());
        BalanceAccount sellerReceive = new BalanceAccount(seller.userId(), symbol.quoteAsset());

        BigDecimal quantity = exact(trade.quantity());
        BigDecimal notional = multiply(trade.price(), quantity);
        Set<BalanceAccount> receiving = new LinkedHashSet<>();
        addReceivingAccounts(receiving, buyer, buyerReceive, quantity);
        addReceivingAccounts(receiving, seller, sellerReceive, notional);
        // Concurrent inserts of new accounts follow a common key order. Existing rows are
        // subsequently locked by ID, including the treasury and any funding accounts.
        receiving.stream()
                .sorted(ACCOUNT_KEY_ORDER)
                .forEach(
                        account ->
                                repository.ensureBalance(
                                        UuidCreator.getTimeOrderedEpoch(), account));

        Set<BalanceAccount> accounts = new LinkedHashSet<>(receiving);
        accounts.add(buyOrder.account());
        accounts.add(sellOrder.account());
        Map<BalanceAccount, UUID> ids = new HashMap<>();
        for (Balance balance : repository.lockBalances(List.copyOf(accounts))) {
            ids.put(new BalanceAccount(balance.userId(), balance.asset()), balance.id());
        }
        if (ids.size() != accounts.size()) {
            throw new IllegalStateException(
                    "Missing settlement account for trade " + trade.tradeId());
        }

        Journal journal = new Journal(ids, trade.tradeId());
        applyFill(journal, buyOrder, buyer, buyerReceive, quantity, notional, quantity);
        applyFill(journal, sellOrder, seller, sellerReceive, quantity, quantity, notional);
        journal.publish(BalanceUpdateReason.TRADE_SETTLEMENT, trade.tradeId().toString());
    }

    @Transactional
    public void terminate(OrderTerminationEvent event) {
        if (!repository.claimEvent(event.eventId(), CONSUMER_GROUP)) {
            return;
        }
        FundedOrder order =
                fundedOrder(event.orderId(), event.userId(), event.side(), event.symbol());
        Balance balance = repository.lockBalances(List.of(order.account())).getFirst();
        Journal journal = new Journal(Map.of(order.account(), balance.id()), null);
        OrderSettlement progress =
                repository.findOrderSettlement(order.id()).orElse(OrderSettlement.EMPTY);
        BigDecimal remaining = remainingHold(order, progress);

        BigDecimal terminalQuantity =
                switch (event) {
                    case OrderCancelledEvent cancelled -> cancelled.filledQuantity();
                    case OrderExpiredEvent expired -> expired.filledQuantity();
                    // The matching engine emits a rejection before any fill.
                    case OrderRejectedEvent rejected -> ZERO;
                };
        BigDecimal filledAtTermination =
                terminalQuantity != null
                        ? terminalQuantity
                        : inferLegacyTerminalQuantity(event, order.reserved(), progress);
        if (filledAtTermination == null) {
            // Older events carry the amount that is safe to release even if fills are still in
            // flight.
            if (remaining.signum() > 0 && !progress.legacyTerminationPending()) {
                BigDecimal release =
                        legacyReleaseAmount(event).subtract(internalRelease(order)).max(ZERO);
                if (release.compareTo(remaining) > 0) {
                    throw new IllegalStateException(
                            "Release exceeds reservation for order " + order.id());
                }
                if (release.signum() == 0) {
                    // Invalidate releases that read the old account version even without a posting.
                    repository.adjustLockedAccount(balance.id(), ZERO, ZERO);
                }
                journal.release(order, release);
                repository.saveOrderSettlement(
                        order.id(),
                        new OrderSettlement(
                                progress.filledQuantity(), progress.holdDebited(), null, true));
                journal.publish(
                        BalanceUpdateReason.ORDER_TERMINATION_RELEASE, order.id().toString());
            }
            return;
        }

        BigDecimal target = exact(filledAtTermination);
        validateTerminalQuantity(order, progress.terminalQuantity(), target);
        int comparison = progress.filledQuantity().compareTo(target);
        if (comparison > 0) {
            throw new IllegalStateException(
                    "Termination precedes settled fills for order " + order.id());
        }
        if (comparison == 0) {
            journal.release(order, remaining);
        } else {
            // Invalidate optimistic releases that read this account before the pending fill was
            // recorded.
            repository.adjustLockedAccount(balance.id(), ZERO, ZERO);
        }
        repository.saveOrderSettlement(
                order.id(),
                new OrderSettlement(progress.filledQuantity(), progress.holdDebited(), target));
        journal.publish(BalanceUpdateReason.ORDER_TERMINATION_RELEASE, order.id().toString());
    }

    private void applyFill(
            Journal journal,
            FundedOrder order,
            TradeParticipant participant,
            BalanceAccount receiveAccount,
            BigDecimal quantity,
            BigDecimal spent,
            BigDecimal received) {
        OrderSettlement progress =
                repository.findOrderSettlement(order.id()).orElse(OrderSettlement.EMPTY);
        BigDecimal filled = exact(participant.cumulativeFilledQuantity());
        BigDecimal target = progress.terminalQuantity();
        if (participant.status() == OrderStatus.FILLED) {
            validateTerminalQuantity(order, target, filled);
            target = filled;
        } else if (participant.status() != OrderStatus.PARTIALLY_FILLED) {
            throw new IllegalStateException("Invalid fill status for order " + order.id());
        }
        if (progress.filledQuantity().add(quantity).compareTo(filled) != 0
                || (target != null && filled.compareTo(target) > 0)) {
            throw new IllegalStateException("Unexpected cumulative fill for order " + order.id());
        }

        BigDecimal remaining = remainingHold(order, progress).subtract(spent);
        BigDecimal improvement =
                participant.isBuy() && participant.releasedQuoteAmount() != null
                        ? exact(participant.releasedQuoteAmount())
                        : ZERO;
        boolean terminal = target != null && filled.compareTo(target) == 0;
        if (remaining.compareTo(improvement) < 0) {
            throw new IllegalStateException("Trade exceeds reservation for order " + order.id());
        }

        journal.trade(order.account(), HOLD_CONSUME, spent, DEBIT, ZERO, spent.negate());
        journal.trade(receiveAccount, TRADE_CREDIT, received, CREDIT, received, ZERO);
        BigDecimal fee = exact(participant.fee());
        journal.trade(receiveAccount, FEE_DEBIT, fee, DEBIT, fee.negate(), ZERO);
        journal.trade(treasury(receiveAccount), FEE_CREDIT, fee, CREDIT, fee, ZERO);

        BigDecimal holdDebited = progress.holdDebited().add(spent);
        if (terminal) {
            journal.release(order, remaining);
        } else {
            journal.trade(
                    order.account(),
                    HOLD_RELEASE,
                    improvement,
                    CREDIT,
                    improvement,
                    improvement.negate());
            holdDebited = holdDebited.add(improvement);
        }
        repository.saveOrderSettlement(
                order.id(),
                new OrderSettlement(
                        filled,
                        holdDebited,
                        target,
                        target == null && progress.legacyTerminationPending()));
    }

    private FundedOrder fundedOrder(UUID orderId, UUID user, OrderSide side, Symbol symbol) {
        String asset = side == OrderSide.BUY ? symbol.quoteAsset() : symbol.baseAsset();
        LedgerEntry reservation =
                repository
                        .findHoldPlaceByOrderId(orderId)
                        .orElseThrow(
                                () ->
                                        new IllegalStateException(
                                                "Missing reservation for order " + orderId));
        if (!reservation.userId().equals(user) || !reservation.asset().equals(asset)) {
            throw new IllegalStateException("Mismatched reservation for order " + orderId);
        }
        return new FundedOrder(orderId, new BalanceAccount(user, asset), reservation.amount());
    }

    private BigDecimal remainingHold(FundedOrder order, OrderSettlement progress) {
        BigDecimal settlementRelease =
                repository
                        .findSettlementReleaseByOrderId(order.id())
                        .map(LedgerEntry::amount)
                        .orElse(ZERO);
        return progress.remainingHold(
                order.reserved(), internalRelease(order).add(settlementRelease));
    }

    private BigDecimal internalRelease(FundedOrder order) {
        return repository
                .findHoldReleaseByOrderId(order.id())
                .map(LedgerEntry::amount)
                .orElse(ZERO);
    }

    private static void validateTerminalQuantity(
            FundedOrder order, BigDecimal known, BigDecimal target) {
        if (known != null && known.compareTo(target) != 0) {
            throw new IllegalStateException(
                    "Conflicting terminal quantity for order " + order.id());
        }
    }

    private static BigDecimal inferLegacyTerminalQuantity(
            OrderTerminationEvent event, BigDecimal reserved, OrderSettlement progress) {
        BigDecimal minimumOriginal = progress.filledQuantity().add(event.remainingQuantity());
        if (event.side() == OrderSide.SELL) {
            return reserved.subtract(event.remainingQuantity());
        }
        if (event.price() == null) {
            return null;
        }
        // A limit buy reserved ceil(price * original quantity) at the ledger scale. Recover the
        // original quantity only when the reservation and already settled fills uniquely identify
        // it.
        BigDecimal price = event.price();
        BigDecimal maxOriginal = reserved.divide(price, FixedPoint.PRECISION, RoundingMode.DOWN);
        if (maxOriginal.compareTo(minimumOriginal) < 0
                || maxOriginal
                                .multiply(price)
                                .setScale(FixedPoint.PRECISION, RoundingMode.CEILING)
                                .compareTo(reserved)
                        != 0) {
            return null;
        }
        BigDecimal previous = maxOriginal.subtract(MIN_UNIT);
        if (previous.compareTo(minimumOriginal) < 0
                || previous.multiply(price).compareTo(reserved.subtract(MIN_UNIT)) <= 0) {
            return maxOriginal.subtract(event.remainingQuantity());
        }
        return null;
    }

    private static BigDecimal legacyReleaseAmount(OrderTerminationEvent event) {
        if (event.quoteAmount() != null) {
            return exact(event.quoteAmount());
        }
        if (event.price() != null) {
            return multiply(event.price(), event.remainingQuantity());
        }
        throw new IllegalStateException("Missing quote release for order " + event.orderId());
    }

    private static void addReceivingAccounts(
            Set<BalanceAccount> accounts,
            TradeParticipant participant,
            BalanceAccount account,
            BigDecimal received) {
        BigDecimal fee = exact(participant.fee());
        if (!participant.feeAsset().code().equals(account.asset()) || fee.compareTo(received) > 0) {
            throw new IllegalStateException("Invalid fee for order " + participant.orderId());
        }
        if (received.signum() > 0) {
            accounts.add(account);
        }
        if (fee.signum() > 0) {
            accounts.add(treasury(account));
        }
    }

    private static BalanceAccount treasury(BalanceAccount account) {
        return new BalanceAccount(TREASURY_USER_ID, account.asset());
    }

    private static BigDecimal multiply(BigDecimal price, BigDecimal quantity) {
        return FixedPoint.toBigDecimal(
                FixedPoint.multiply(
                        FixedPoint.fromBigDecimal(price), FixedPoint.fromBigDecimal(quantity)));
    }

    private static BigDecimal exact(BigDecimal amount) {
        return FixedPoint.toBigDecimal(FixedPoint.fromBigDecimal(amount));
    }

    private record FundedOrder(UUID id, BalanceAccount account, BigDecimal reserved) {}

    private final class Journal {

        private final Map<BalanceAccount, UUID> ids;
        private final UUID tradeId;
        private final Instant postedAt = Instant.now();
        private final List<Balance> updatedBalances = new ArrayList<>();

        private Journal(Map<BalanceAccount, UUID> ids, UUID tradeId) {
            this.ids = ids;
            this.tradeId = tradeId;
        }

        private void release(FundedOrder order, BigDecimal amount) {
            post(
                    order.account(),
                    HOLD_RELEASE,
                    amount,
                    CREDIT,
                    amount,
                    amount.negate(),
                    LedgerSourceType.ORDER_SETTLEMENT,
                    order.id());
        }

        private void trade(
                BalanceAccount account,
                LedgerEntryType type,
                BigDecimal amount,
                LedgerDirection direction,
                BigDecimal availableDelta,
                BigDecimal lockedDelta) {
            post(
                    account,
                    type,
                    amount,
                    direction,
                    availableDelta,
                    lockedDelta,
                    LedgerSourceType.TRADE,
                    tradeId);
        }

        private void post(
                BalanceAccount account,
                LedgerEntryType type,
                BigDecimal amount,
                LedgerDirection direction,
                BigDecimal availableDelta,
                BigDecimal lockedDelta,
                LedgerSourceType sourceType,
                UUID sourceId) {
            if (amount.signum() == 0) {
                return;
            }
            Balance balance =
                    repository.adjustLockedAccount(ids.get(account), availableDelta, lockedDelta);
            updatedBalances.add(balance);
            repository.insertLedgerEntry(
                    new LedgerEntry(
                            UuidCreator.getTimeOrderedEpoch(),
                            account.userId(),
                            account.asset(),
                            type,
                            amount,
                            direction,
                            balance.available(),
                            balance.locked(),
                            sourceType,
                            sourceId.toString(),
                            null,
                            postedAt));
        }

        private void publish(BalanceUpdateReason reason, String referenceId) {
            balanceEventPublisher.publishGroupedAfterCommit(
                    reason, referenceId, updatedBalances, postedAt);
        }
    }
}
