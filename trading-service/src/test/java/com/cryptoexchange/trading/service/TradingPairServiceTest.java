package com.cryptoexchange.trading.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.cryptoexchange.common.enums.ErrorCode;
import com.cryptoexchange.common.exception.ResourceNotFoundException;
import com.cryptoexchange.trading.domain.TradingPair;
import com.cryptoexchange.trading.domain.TradingPairStatus;
import com.cryptoexchange.trading.dto.TradingPairResponse;
import com.cryptoexchange.trading.repository.TradingPairRepository;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class TradingPairServiceTest {

    @Mock private TradingPairRepository tradingPairRepository;

    private TradingPairService tradingPairService;

    @BeforeEach
    void setUp() {
        tradingPairService = new TradingPairService(tradingPairRepository);
    }

    @Test
    @DisplayName("getActiveTradingPairs returns all active pairs mapped to responses")
    void shouldReturnActiveTradingPairs() {
        UUID btcId = UUID.fromString("01930000-0000-7000-8000-000000000001");
        UUID ethId = UUID.fromString("01930000-0000-7000-8000-000000000002");
        Instant now = Instant.parse("2026-11-12T00:00:00Z");

        TradingPair btcPair =
                new TradingPair(
                        btcId,
                        "BTC_USDT",
                        "BTC",
                        "USDT",
                        TradingPairStatus.TRADING,
                        2,
                        5,
                        new BigDecimal("0.01000000"),
                        new BigDecimal("0.00001000"),
                        new BigDecimal("0.00001000"),
                        new BigDecimal("100.00000000"),
                        new BigDecimal("1000.00000000"),
                        new BigDecimal("1000000.00000000"),
                        new BigDecimal("5.00000000"),
                        new BigDecimal("0.001000"),
                        new BigDecimal("0.001000"),
                        now,
                        now);

        TradingPair ethPair =
                new TradingPair(
                        ethId,
                        "ETH_USDT",
                        "ETH",
                        "USDT",
                        TradingPairStatus.TRADING,
                        2,
                        4,
                        new BigDecimal("0.01000000"),
                        new BigDecimal("0.00010000"),
                        new BigDecimal("0.00010000"),
                        new BigDecimal("1000.00000000"),
                        new BigDecimal("100.00000000"),
                        new BigDecimal("100000.00000000"),
                        new BigDecimal("5.00000000"),
                        new BigDecimal("0.001000"),
                        new BigDecimal("0.001000"),
                        now,
                        now);

        when(tradingPairRepository.findByStatusOrderBySymbolAsc(TradingPairStatus.TRADING))
                .thenReturn(List.of(btcPair, ethPair));

        List<TradingPairResponse> responses = tradingPairService.getActiveTradingPairs();

        assertThat(responses).hasSize(2);

        TradingPairResponse first = responses.get(0);
        assertThat(first.id()).isEqualTo(btcId);
        assertThat(first.symbol()).isEqualTo("BTC_USDT");
        assertThat(first.displaySymbol()).isEqualTo("BTC/USDT");
        assertThat(first.baseAsset()).isEqualTo("BTC");
        assertThat(first.quoteAsset()).isEqualTo("USDT");
        assertThat(first.status()).isEqualTo(TradingPairStatus.TRADING);
        assertThat(first.pricePrecision()).isEqualTo(2);
        assertThat(first.quantityPrecision()).isEqualTo(5);
        assertThat(first.tickSize()).isEqualByComparingTo("0.01000000");
        assertThat(first.stepSize()).isEqualByComparingTo("0.00001000");
        assertThat(first.minQuantity()).isEqualByComparingTo("0.00001000");
        assertThat(first.maxQuantity()).isEqualByComparingTo("100.00000000");
        assertThat(first.minPrice()).isEqualByComparingTo("1000.00000000");
        assertThat(first.maxPrice()).isEqualByComparingTo("1000000.00000000");
        assertThat(first.minNotional()).isEqualByComparingTo("5.00000000");
        assertThat(first.makerFeeRate()).isEqualByComparingTo("0.001000");
        assertThat(first.takerFeeRate()).isEqualByComparingTo("0.001000");

        TradingPairResponse second = responses.get(1);
        assertThat(second.id()).isEqualTo(ethId);
        assertThat(second.symbol()).isEqualTo("ETH_USDT");
        assertThat(second.displaySymbol()).isEqualTo("ETH/USDT");

        verify(tradingPairRepository).findByStatusOrderBySymbolAsc(TradingPairStatus.TRADING);
    }

    @Test
    @DisplayName("getActiveTradingPairs returns empty list when no pairs found")
    void shouldReturnEmptyListWhenNoActivePairs() {
        when(tradingPairRepository.findByStatusOrderBySymbolAsc(TradingPairStatus.TRADING))
                .thenReturn(Collections.emptyList());

        List<TradingPairResponse> responses = tradingPairService.getActiveTradingPairs();

        assertThat(responses).isEmpty();
        verify(tradingPairRepository).findByStatusOrderBySymbolAsc(TradingPairStatus.TRADING);
    }

    @Test
    @DisplayName("getTradingPairBySymbol returns response when pair exists")
    void shouldReturnTradingPairBySymbol() {
        UUID btcId = UUID.fromString("01930000-0000-7000-8000-000000000001");
        Instant now = Instant.parse("2026-11-12T00:00:00Z");
        TradingPair btcPair =
                new TradingPair(
                        btcId,
                        "BTC_USDT",
                        "BTC",
                        "USDT",
                        TradingPairStatus.TRADING,
                        2,
                        5,
                        new BigDecimal("0.01000000"),
                        new BigDecimal("0.00001000"),
                        new BigDecimal("0.00001000"),
                        new BigDecimal("100.00000000"),
                        new BigDecimal("1000.00000000"),
                        new BigDecimal("1000000.00000000"),
                        new BigDecimal("5.00000000"),
                        new BigDecimal("0.001000"),
                        new BigDecimal("0.001000"),
                        now,
                        now);

        when(tradingPairRepository.findBySymbol("BTC_USDT")).thenReturn(Optional.of(btcPair));

        TradingPairResponse response = tradingPairService.getTradingPairBySymbol("BTC_USDT");

        assertThat(response.id()).isEqualTo(btcId);
        assertThat(response.symbol()).isEqualTo("BTC_USDT");
        assertThat(response.displaySymbol()).isEqualTo("BTC/USDT");
        assertThat(response.status()).isEqualTo(TradingPairStatus.TRADING);
        verify(tradingPairRepository).findBySymbol("BTC_USDT");
    }

    @Test
    @DisplayName("getTradingPairBySymbol normalizes lowercase and hyphenated symbol input")
    void shouldNormalizeSymbolBeforeQueryingRepository() {
        UUID btcId = UUID.fromString("01930000-0000-7000-8000-000000000001");
        Instant now = Instant.parse("2026-11-12T00:00:00Z");
        TradingPair btcPair =
                new TradingPair(
                        btcId,
                        "BTC_USDT",
                        "BTC",
                        "USDT",
                        TradingPairStatus.TRADING,
                        2,
                        5,
                        new BigDecimal("0.01000000"),
                        new BigDecimal("0.00001000"),
                        new BigDecimal("0.00001000"),
                        new BigDecimal("100.00000000"),
                        new BigDecimal("1000.00000000"),
                        new BigDecimal("1000000.00000000"),
                        new BigDecimal("5.00000000"),
                        new BigDecimal("0.001000"),
                        new BigDecimal("0.001000"),
                        now,
                        now);

        when(tradingPairRepository.findBySymbol("BTC_USDT")).thenReturn(Optional.of(btcPair));

        TradingPairResponse response = tradingPairService.getTradingPairBySymbol("  btc-usdt  ");

        assertThat(response.symbol()).isEqualTo("BTC_USDT");
        verify(tradingPairRepository).findBySymbol("BTC_USDT");
    }

    @Test
    @DisplayName("getTradingPairBySymbol returns HALTED pair with status HALTED")
    void shouldReturnHaltedTradingPair() {
        UUID haltedId = UUID.fromString("01930000-0000-7000-8000-000000000099");
        Instant now = Instant.parse("2026-11-12T00:00:00Z");
        TradingPair haltedPair =
                new TradingPair(
                        haltedId,
                        "ADA_USDT",
                        "ADA",
                        "USDT",
                        TradingPairStatus.HALTED,
                        4,
                        2,
                        new BigDecimal("0.00010000"),
                        new BigDecimal("0.01000000"),
                        new BigDecimal("0.01000000"),
                        new BigDecimal("10000.00000000"),
                        new BigDecimal("0.10000000"),
                        new BigDecimal("100.00000000"),
                        new BigDecimal("5.00000000"),
                        new BigDecimal("0.001000"),
                        new BigDecimal("0.001000"),
                        now,
                        now);

        when(tradingPairRepository.findBySymbol("ADA_USDT")).thenReturn(Optional.of(haltedPair));

        TradingPairResponse response = tradingPairService.getTradingPairBySymbol("ADA_USDT");

        assertThat(response.symbol()).isEqualTo("ADA_USDT");
        assertThat(response.status()).isEqualTo(TradingPairStatus.HALTED);
        verify(tradingPairRepository).findBySymbol("ADA_USDT");
    }

    @Test
    @DisplayName(
            "getTradingPairBySymbol throws ResourceNotFoundException when symbol not in repository")
    void shouldThrowNotFoundWhenSymbolNotInRepository() {
        when(tradingPairRepository.findBySymbol("UNKNOWN_USDT")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> tradingPairService.getTradingPairBySymbol("UNKNOWN_USDT"))
                .isInstanceOf(ResourceNotFoundException.class)
                .satisfies(
                        ex -> {
                            ResourceNotFoundException rnf = (ResourceNotFoundException) ex;
                            assertThat(rnf.getErrorCode())
                                    .isEqualTo(ErrorCode.TRADING_PAIR_NOT_FOUND);
                            assertThat(rnf.getMessage())
                                    .contains("Trading pair not found: UNKNOWN_USDT");
                        });

        verify(tradingPairRepository).findBySymbol("UNKNOWN_USDT");
    }
}
