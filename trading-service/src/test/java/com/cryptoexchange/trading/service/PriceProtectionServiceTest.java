package com.cryptoexchange.trading.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.cryptoexchange.common.enums.ErrorCode;
import com.cryptoexchange.common.enums.OrderType;
import com.cryptoexchange.common.exception.BusinessException;
import com.cryptoexchange.common.model.Symbol;
import com.cryptoexchange.trading.config.PriceProtectionProperties;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class PriceProtectionServiceTest {

    private static final Symbol BTC_USDT = Symbol.of("BTC_USDT");
    private static final BigDecimal REF_PRICE = new BigDecimal("50000.00");

    @Mock private ReferencePriceProvider referencePriceProvider;

    private SimpleMeterRegistry meterRegistry;
    private PriceProtectionService service;

    @BeforeEach
    void setUp() {
        meterRegistry = new SimpleMeterRegistry();
        PriceProtectionProperties properties =
                new PriceProtectionProperties(true, new BigDecimal("10"), Duration.ofSeconds(60));
        service =
                new PriceProtectionService(
                        properties, referencePriceProvider, Optional.of(meterRegistry));
    }

    @Test
    @DisplayName(
            "LIMIT order deviating +15% from reference price is rejected with CIRCUIT_BREAKER_TRIGGERED")
    void shouldRejectLimitOrderExceedingUpperThreshold() {
        when(referencePriceProvider.getReferencePrice(BTC_USDT))
                .thenReturn(new ReferencePriceSnapshot(REF_PRICE, Instant.now()));

        assertThatThrownBy(
                        () ->
                                service.validateOrderPrice(
                                        BTC_USDT,
                                        OrderType.LIMIT,
                                        new BigDecimal("57500.00"),
                                        null))
                .isInstanceOf(BusinessException.class)
                .satisfies(
                        ex -> {
                            BusinessException be = (BusinessException) ex;
                            assertThat(be.getErrorCode())
                                    .isEqualTo(ErrorCode.CIRCUIT_BREAKER_TRIGGERED);
                            assertThat(be.getMessage()).contains("50000");
                            assertThat(be.getMessage()).contains("+15.00%");
                            assertThat(be.getMessage()).contains("±10%");
                        });

        assertThat(
                        meterRegistry
                                .counter("trading.price_protection.rejected", "order_type", "LIMIT")
                                .count())
                .isEqualTo(1.0);
    }

    @Test
    @DisplayName("LIMIT order at exact ±10% boundary is accepted")
    void shouldAllowLimitOrderAtExactTenPercentBoundary() {
        when(referencePriceProvider.getReferencePrice(BTC_USDT))
                .thenReturn(new ReferencePriceSnapshot(REF_PRICE, Instant.now()));

        assertThatCode(
                        () ->
                                service.validateOrderPrice(
                                        BTC_USDT,
                                        OrderType.LIMIT,
                                        new BigDecimal("55000.00"),
                                        null))
                .doesNotThrowAnyException();

        assertThatCode(
                        () ->
                                service.validateOrderPrice(
                                        BTC_USDT,
                                        OrderType.LIMIT,
                                        new BigDecimal("45000.00"),
                                        null))
                .doesNotThrowAnyException();
    }

    @Test
    @DisplayName(
            "LIMIT order deviating -15% from reference price is rejected with signed negative deviation")
    void shouldRejectLimitOrderBelowLowerThreshold() {
        when(referencePriceProvider.getReferencePrice(BTC_USDT))
                .thenReturn(new ReferencePriceSnapshot(REF_PRICE, Instant.now()));

        assertThatThrownBy(
                        () ->
                                service.validateOrderPrice(
                                        BTC_USDT,
                                        OrderType.LIMIT,
                                        new BigDecimal("42500.00"),
                                        null))
                .isInstanceOf(BusinessException.class)
                .satisfies(
                        ex -> {
                            BusinessException be = (BusinessException) ex;
                            assertThat(be.getErrorCode())
                                    .isEqualTo(ErrorCode.CIRCUIT_BREAKER_TRIGGERED);
                            assertThat(be.getMessage()).contains("50000");
                            assertThat(be.getMessage()).contains("-15.00%");
                        });
    }

    @Test
    @DisplayName("STOP_LIMIT order validates price against stopPrice locally without calling Redis")
    void shouldValidateStopLimitAgainstStopPriceWithoutRedis() {
        assertThatCode(
                        () ->
                                service.validateOrderPrice(
                                        BTC_USDT,
                                        OrderType.STOP_LIMIT,
                                        new BigDecimal("41800.00"),
                                        new BigDecimal("42000.00")))
                .doesNotThrowAnyException();

        verifyNoInteractions(referencePriceProvider);
    }

    @Test
    @DisplayName("STOP_LIMIT order with price deviating >10% from stopPrice is rejected")
    void shouldRejectStopLimitDeviatingFromStopPrice() {
        assertThatThrownBy(
                        () ->
                                service.validateOrderPrice(
                                        BTC_USDT,
                                        OrderType.STOP_LIMIT,
                                        new BigDecimal("35000.00"),
                                        new BigDecimal("42000.00")))
                .isInstanceOf(BusinessException.class)
                .satisfies(
                        ex -> {
                            BusinessException be = (BusinessException) ex;
                            assertThat(be.getErrorCode())
                                    .isEqualTo(ErrorCode.CIRCUIT_BREAKER_TRIGGERED);
                            assertThat(be.getMessage()).contains("stop price 42000");
                            assertThat(be.getMessage()).contains("-16.67%");
                        });

        verifyNoInteractions(referencePriceProvider);
        assertThat(
                        meterRegistry
                                .counter(
                                        "trading.price_protection.rejected",
                                        "order_type",
                                        "STOP_LIMIT")
                                .count())
                .isEqualTo(1.0);
    }

    @Test
    @DisplayName("MARKET order collar computes inclusive ±10% bounds around reference price")
    void shouldComputeMarketOrderPriceCollar() {
        when(referencePriceProvider.getReferencePrice(BTC_USDT))
                .thenReturn(new ReferencePriceSnapshot(REF_PRICE, Instant.now()));

        PriceCollar collar = service.validateMarketOrderCollar(BTC_USDT).orElseThrow();

        assertThat(collar.referencePrice()).isEqualByComparingTo("50000.00");
        assertThat(collar.minPrice()).isEqualByComparingTo("45000.00");
        assertThat(collar.maxPrice()).isEqualByComparingTo("55000.00");
    }

    @Test
    @DisplayName("Disabled price protection kill-switch skips validation without calling Redis")
    void shouldBypassValidationWhenDisabled() {
        PriceProtectionProperties disabledProps =
                new PriceProtectionProperties(false, new BigDecimal("10"), Duration.ofSeconds(60));
        PriceProtectionService disabledService =
                new PriceProtectionService(
                        disabledProps, referencePriceProvider, Optional.of(meterRegistry));

        assertThatCode(
                        () ->
                                disabledService.validateOrderPrice(
                                        BTC_USDT,
                                        OrderType.LIMIT,
                                        new BigDecimal("999999.00"),
                                        null))
                .doesNotThrowAnyException();
        assertThat(disabledService.validateMarketOrderCollar(BTC_USDT)).isEmpty();

        verifyNoInteractions(referencePriceProvider);
    }
}
