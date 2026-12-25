package com.cryptoexchange.wallet.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import com.cryptoexchange.common.enums.CancellationReason;
import com.cryptoexchange.common.enums.OrderSide;
import com.cryptoexchange.common.enums.OrderStatus;
import com.cryptoexchange.common.event.OrderCancelledEvent;
import com.cryptoexchange.common.event.OrderExpiredEvent;
import com.cryptoexchange.common.event.TradeExecutedEvent;
import com.cryptoexchange.common.event.TradeParticipant;
import com.cryptoexchange.common.model.Symbol;
import com.cryptoexchange.wallet.domain.Balance;
import com.cryptoexchange.wallet.domain.BalanceAccount;
import com.cryptoexchange.wallet.domain.LedgerDirection;
import com.cryptoexchange.wallet.domain.LedgerEntry;
import com.cryptoexchange.wallet.domain.LedgerEntryType;
import com.cryptoexchange.wallet.domain.LedgerSourceType;
import com.cryptoexchange.wallet.domain.OrderSettlement;
import com.cryptoexchange.wallet.kafka.BalanceEventPublisher;
import com.cryptoexchange.wallet.repository.WalletRepository;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class SettlementServiceTest {

    private static final Symbol SYMBOL = Symbol.of("BTC_USDT");
    private static final Instant NOW = Instant.parse("2026-01-01T00:00:00Z");
    private static final BigDecimal TWO = BigDecimal.valueOf(2);
    private static final String GROUP = SettlementService.CONSUMER_GROUP;

    @Mock private WalletRepository repository;
    @Mock private BalanceEventPublisher balanceEventPublisher;

    @Test
    void skipsAlreadyProcessedTrade() {
        TradeExecutedEvent trade = trade(OrderStatus.FILLED, BigDecimal.ONE);
        new SettlementService(repository, balanceEventPublisher).settle(trade);
        verify(repository).claimEvent(trade.eventId(), GROUP);
        verifyNoMoreInteractions(repository);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void settlesAtMatchingPrecisionAndReturnsPriceImprovement(boolean terminal) {
        TradeExecutedEvent trade =
                trade(terminal ? OrderStatus.FILLED : OrderStatus.PARTIALLY_FILLED, BigDecimal.ONE);
        TradeParticipant buy = trade.buyer();
        TradeParticipant sell = trade.seller();
        when(repository.claimEvent(trade.eventId(), GROUP)).thenReturn(true);
        reserve(buy.orderId(), buy.userId(), "USDT", new BigDecimal("24.80"));
        reserve(sell.orderId(), sell.userId(), "BTC", BigDecimal.ONE);
        when(repository.lockBalances(anyList()))
                .thenAnswer(
                        invocation -> {
                            List<BalanceAccount> accounts = invocation.getArgument(0);
                            return accounts.stream()
                                    .map(account -> balance(account.userId(), account.asset()))
                                    .toList();
                        });
        when(repository.adjustLockedAccount(any(), any(), any()))
                .thenReturn(balance(buy.userId(), "USDT"));

        new SettlementService(repository, balanceEventPublisher).settle(trade);

        ArgumentCaptor<LedgerEntry> entries = ArgumentCaptor.forClass(LedgerEntry.class);
        verify(repository, atLeastOnce()).insertLedgerEntry(entries.capture());
        assertThat(entries.getAllValues())
                .filteredOn(entry -> entry.userId().equals(buy.userId()))
                .satisfiesExactly(
                        debit -> assertEntry(debit, LedgerEntryType.HOLD_CONSUME, "10.12"),
                        credit -> assertEntry(credit, LedgerEntryType.TRADE_CREDIT, "1"),
                        fee -> assertEntry(fee, LedgerEntryType.FEE_DEBIT, "0.05"),
                        release -> {
                            assertEntry(
                                    release,
                                    LedgerEntryType.HOLD_RELEASE,
                                    terminal ? "14.68" : "2.28");
                            assertThat(release.sourceId())
                                    .isEqualTo(
                                            terminal
                                                    ? buy.orderId().toString()
                                                    : trade.tradeId().toString());
                        });
    }

    @Test
    void waitsForExpectedFillBeforeReleasingAnExpiredOrder() {
        UUID order = UUID.randomUUID();
        UUID buyer = UUID.randomUUID();
        OrderExpiredEvent expired =
                new OrderExpiredEvent(
                        UUID.randomUUID(),
                        NOW,
                        null,
                        order,
                        buyer,
                        SYMBOL,
                        OrderSide.BUY,
                        null,
                        BigDecimal.ONE,
                        null,
                        TWO);
        when(repository.claimEvent(expired.eventId(), GROUP)).thenReturn(true);
        reserve(order, buyer, "USDT", new BigDecimal("120"));
        when(repository.lockBalances(List.of(new BalanceAccount(buyer, "USDT"))))
                .thenReturn(List.of(balance(buyer, "USDT")));

        new SettlementService(repository, balanceEventPublisher).terminate(expired);

        ArgumentCaptor<OrderSettlement> progress = ArgumentCaptor.forClass(OrderSettlement.class);
        verify(repository).saveOrderSettlement(eq(order), progress.capture());
        assertThat(progress.getValue().terminalQuantity()).isEqualByComparingTo(TWO);
        assertThat(progress.getValue().filledQuantity()).isZero();
        verify(repository, never()).insertLedgerEntry(any());
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void releasesLegacyAndCurrentCancellation(boolean legacy) {
        UUID order = UUID.randomUUID();
        UUID seller = UUID.randomUUID();
        OrderCancelledEvent cancel =
                new OrderCancelledEvent(
                        UUID.randomUUID(),
                        NOW,
                        null,
                        order,
                        seller,
                        SYMBOL,
                        OrderSide.SELL,
                        BigDecimal.TEN,
                        BigDecimal.ONE,
                        null,
                        CancellationReason.USER_REQUESTED,
                        legacy ? null : BigDecimal.ZERO);
        when(repository.claimEvent(cancel.eventId(), GROUP)).thenReturn(true);
        reserve(order, seller, "BTC", BigDecimal.ONE);
        when(repository.lockBalances(List.of(new BalanceAccount(seller, "BTC"))))
                .thenReturn(List.of(balance(seller, "BTC")));
        when(repository.adjustLockedAccount(any(), any(), any()))
                .thenReturn(balance(seller, "BTC"));

        new SettlementService(repository, balanceEventPublisher).terminate(cancel);

        ArgumentCaptor<LedgerEntry> entry = ArgumentCaptor.forClass(LedgerEntry.class);
        verify(repository).insertLedgerEntry(entry.capture());
        assertEntry(entry.getValue(), LedgerEntryType.HOLD_RELEASE, "1");
        assertThat(entry.getValue().sourceId()).isEqualTo(order.toString());
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void releasesLegacyBuyQuoteWithoutGuessingAmbiguousFills(boolean ambiguous) {
        UUID order = UUID.randomUUID();
        UUID buyer = UUID.randomUUID();
        BigDecimal price = ambiguous ? new BigDecimal("0.20") : new BigDecimal("100.00000001");
        BigDecimal remaining = ambiguous ? BigDecimal.TEN : new BigDecimal("0.10");
        BigDecimal quote = ambiguous ? TWO : BigDecimal.TEN;
        BigDecimal reserved = ambiguous ? BigDecimal.TEN : new BigDecimal("10.00000001");
        OrderCancelledEvent event =
                new OrderCancelledEvent(
                        UUID.randomUUID(),
                        NOW,
                        null,
                        order,
                        buyer,
                        SYMBOL,
                        OrderSide.BUY,
                        price,
                        remaining,
                        quote,
                        CancellationReason.USER_REQUESTED);
        when(repository.claimEvent(event.eventId(), GROUP)).thenReturn(true);
        reserve(order, buyer, "USDT", reserved);
        when(repository.lockBalances(List.of(new BalanceAccount(buyer, "USDT"))))
                .thenReturn(List.of(balance(buyer, "USDT")));
        when(repository.adjustLockedAccount(any(), any(), any()))
                .thenReturn(balance(buyer, "USDT"));

        new SettlementService(repository, balanceEventPublisher).terminate(event);

        ArgumentCaptor<LedgerEntry> entry = ArgumentCaptor.forClass(LedgerEntry.class);
        verify(repository).insertLedgerEntry(entry.capture());
        assertEntry(
                entry.getValue(), LedgerEntryType.HOLD_RELEASE, ambiguous ? "2" : "10.00000001");
    }

    @ParameterizedTest
    @ValueSource(strings = {"1", "2", "3"})
    void doesNotReleaseLegacyBuyQuoteTwiceAfterInternalRelease(String alreadyReleased) {
        UUID order = UUID.randomUUID();
        UUID buyer = UUID.randomUUID();
        OrderCancelledEvent event =
                new OrderCancelledEvent(
                        UUID.randomUUID(),
                        NOW,
                        null,
                        order,
                        buyer,
                        SYMBOL,
                        OrderSide.BUY,
                        new BigDecimal("0.20"),
                        BigDecimal.TEN,
                        TWO,
                        CancellationReason.USER_REQUESTED);
        BigDecimal priorRelease = new BigDecimal(alreadyReleased);
        when(repository.claimEvent(event.eventId(), GROUP)).thenReturn(true);
        reserve(order, buyer, "USDT", BigDecimal.TEN);
        when(repository.lockBalances(List.of(new BalanceAccount(buyer, "USDT"))))
                .thenReturn(List.of(balance(buyer, "USDT")));
        when(repository.findHoldReleaseByOrderId(order))
                .thenReturn(
                        Optional.of(
                                new LedgerEntry(
                                        UUID.randomUUID(),
                                        buyer,
                                        "USDT",
                                        LedgerEntryType.HOLD_RELEASE,
                                        priorRelease,
                                        LedgerDirection.CREDIT,
                                        priorRelease,
                                        BigDecimal.TEN.subtract(priorRelease),
                                        LedgerSourceType.ORDER,
                                        order.toString(),
                                        null,
                                        NOW)));
        if (priorRelease.compareTo(TWO) < 0) {
            when(repository.adjustLockedAccount(any(), any(), any()))
                    .thenReturn(balance(buyer, "USDT"));
        }

        new SettlementService(repository, balanceEventPublisher).terminate(event);

        if (priorRelease.compareTo(TWO) < 0) {
            ArgumentCaptor<LedgerEntry> entry = ArgumentCaptor.forClass(LedgerEntry.class);
            verify(repository).insertLedgerEntry(entry.capture());
            assertEntry(entry.getValue(), LedgerEntryType.HOLD_RELEASE, "1");
        } else {
            verify(repository, never()).insertLedgerEntry(any());
            verify(repository).adjustLockedAccount(any(), eq(BigDecimal.ZERO), eq(BigDecimal.ZERO));
        }
        verify(repository)
                .saveOrderSettlement(
                        order, new OrderSettlement(BigDecimal.ZERO, BigDecimal.ZERO, null, true));
    }

    @Test
    void rejectsAFillThatSkippedAnEarlierTrade() {
        TradeExecutedEvent trade = trade(OrderStatus.FILLED, TWO);
        when(repository.claimEvent(trade.eventId(), GROUP)).thenReturn(true);
        reserve(trade.buyer().orderId(), trade.buyer().userId(), "USDT", BigDecimal.TEN);
        reserve(trade.seller().orderId(), trade.seller().userId(), "BTC", BigDecimal.ONE);
        when(repository.lockBalances(anyList()))
                .thenAnswer(
                        invocation -> {
                            List<BalanceAccount> accounts = invocation.getArgument(0);
                            return accounts.stream()
                                    .map(account -> balance(account.userId(), account.asset()))
                                    .toList();
                        });

        assertThatThrownBy(
                        () ->
                                new SettlementService(repository, balanceEventPublisher)
                                        .settle(trade))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Unexpected cumulative fill");
        verify(repository, never()).insertLedgerEntry(any());
    }

    private static TradeExecutedEvent trade(OrderStatus status, BigDecimal cumulative) {
        TradeParticipant buyer =
                new TradeParticipant(
                        UUID.randomUUID(),
                        UUID.randomUUID(),
                        OrderSide.BUY,
                        new BigDecimal("0.05"),
                        "BTC",
                        status,
                        cumulative,
                        new BigDecimal("12.40"),
                        new BigDecimal("2.28"));
        TradeParticipant seller =
                new TradeParticipant(
                        UUID.randomUUID(),
                        UUID.randomUUID(),
                        OrderSide.SELL,
                        BigDecimal.ZERO,
                        "USDT",
                        OrderStatus.FILLED,
                        BigDecimal.ONE,
                        null,
                        null);
        return new TradeExecutedEvent(
                UUID.randomUUID(),
                NOW,
                null,
                UUID.randomUUID(),
                SYMBOL,
                new BigDecimal("10.12"),
                BigDecimal.ONE,
                1,
                seller,
                buyer);
    }

    private void reserve(UUID order, UUID user, String asset, BigDecimal amount) {
        when(repository.findHoldPlaceByOrderId(order))
                .thenReturn(
                        Optional.of(
                                new LedgerEntry(
                                        UUID.randomUUID(),
                                        user,
                                        asset,
                                        LedgerEntryType.HOLD_PLACE,
                                        amount,
                                        LedgerDirection.DEBIT,
                                        BigDecimal.ZERO,
                                        amount,
                                        LedgerSourceType.ORDER,
                                        order.toString(),
                                        null,
                                        NOW)));
    }

    private static Balance balance(UUID user, String asset) {
        return new Balance(
                UUID.randomUUID(), user, asset, BigDecimal.ZERO, BigDecimal.ZERO, 0, NOW, NOW);
    }

    private static void assertEntry(LedgerEntry entry, LedgerEntryType type, String amount) {
        assertThat(entry.entryType()).isEqualTo(type);
        assertThat(entry.amount()).isEqualByComparingTo(amount);
    }
}
