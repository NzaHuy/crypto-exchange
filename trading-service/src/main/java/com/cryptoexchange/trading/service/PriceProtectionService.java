package com.cryptoexchange.trading.service;

import com.cryptoexchange.common.enums.ErrorCode;
import com.cryptoexchange.common.enums.OrderType;
import com.cryptoexchange.common.exception.BusinessException;
import com.cryptoexchange.common.model.Symbol;
import com.cryptoexchange.trading.config.PriceProtectionProperties;
import io.micrometer.core.instrument.MeterRegistry;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Objects;
import java.util.Optional;
import org.springframework.stereotype.Service;

/**
 * Pre-trade price protection circuit breaker validating order prices against external reference
 * prices (for {@code LIMIT} orders) or stop prices (for {@code STOP_LIMIT} orders), and providing
 * price collar computation for {@code MARKET} orders.
 */
@Service
public class PriceProtectionService {

    private static final BigDecimal ONE_HUNDRED = new BigDecimal("100");
    private static final String REJECTED_COUNTER_NAME = "trading.price_protection.rejected";
    private static final String TAG_ORDER_TYPE = "order_type";

    private final PriceProtectionProperties properties;
    private final ReferencePriceProvider referencePriceProvider;
    private final MeterRegistry meterRegistry;

    public PriceProtectionService(
            PriceProtectionProperties properties,
            ReferencePriceProvider referencePriceProvider,
            Optional<MeterRegistry> meterRegistry) {
        this.properties = Objects.requireNonNull(properties, "properties must not be null");
        this.referencePriceProvider =
                Objects.requireNonNull(
                        referencePriceProvider, "referencePriceProvider must not be null");
        this.meterRegistry =
                Objects.requireNonNull(meterRegistry, "meterRegistry must not be null")
                        .orElse(null);
    }

    /**
     * Validates an incoming order's price against the configured deviation threshold.
     *
     * @param symbol canonical trading pair symbol
     * @param orderType order type
     * @param price submitted limit price (nullable for {@code MARKET})
     * @param stopPrice submitted stop trigger price (required for {@code STOP_LIMIT})
     */
    public void validateOrderPrice(
            Symbol symbol, OrderType orderType, BigDecimal price, BigDecimal stopPrice) {
        if (!properties.enabled()) {
            return;
        }
        Objects.requireNonNull(symbol, "symbol must not be null");
        Objects.requireNonNull(orderType, "orderType must not be null");

        switch (orderType) {
            case LIMIT -> {
                Objects.requireNonNull(price, "price must not be null for LIMIT orders");
                ReferencePriceSnapshot snapshot = referencePriceProvider.getReferencePrice(symbol);
                validateDeviation(price, snapshot.lastPrice(), "reference price", OrderType.LIMIT);
            }
            case STOP_LIMIT -> {
                Objects.requireNonNull(price, "price must not be null for STOP_LIMIT orders");
                Objects.requireNonNull(
                        stopPrice, "stopPrice must not be null for STOP_LIMIT orders");
                validateDeviation(price, stopPrice, "stop price", OrderType.STOP_LIMIT);
            }
            case MARKET -> validateMarketOrderCollar(symbol);
        }
    }

    /**
     * Validates reference price availability and computes the inclusive price collar for {@code
     * MARKET} orders.
     *
     * @param symbol canonical trading pair symbol
     * @return inclusive price collar around the current reference price, or empty when disabled
     */
    public Optional<PriceCollar> validateMarketOrderCollar(Symbol symbol) {
        if (!properties.enabled()) {
            return Optional.empty();
        }
        return Optional.of(resolveMarketOrderCollar(symbol));
    }

    /**
     * Always resolves a fresh reference price and computes the inclusive price collar for {@code
     * MARKET} orders, regardless of {@code trading.price-protection.enabled}. Fails closed when
     * fresh reference pricing is unavailable.
     *
     * @param symbol canonical trading pair symbol
     * @return inclusive price collar around the current reference price
     */
    public PriceCollar resolveMarketOrderCollar(Symbol symbol) {
        Objects.requireNonNull(symbol, "symbol must not be null");
        ReferencePriceSnapshot snapshot = referencePriceProvider.getReferencePrice(symbol);
        BigDecimal ref = snapshot.lastPrice();
        BigDecimal ratio =
                properties.maxDeviationPercent().divide(ONE_HUNDRED, 8, RoundingMode.HALF_UP);
        BigDecimal delta = ref.multiply(ratio);
        BigDecimal minPrice = ref.subtract(delta).max(BigDecimal.ZERO);
        BigDecimal maxPrice = ref.add(delta);
        return new PriceCollar(ref, minPrice, maxPrice);
    }

    private void validateDeviation(
            BigDecimal price, BigDecimal baseline, String baselineLabel, OrderType orderType) {
        BigDecimal maxPercent = properties.maxDeviationPercent();
        BigDecimal absDiff = price.subtract(baseline).abs();

        // Exact cross-multiplication avoids division rounding errors at the boundary.
        if (absDiff.multiply(ONE_HUNDRED).compareTo(baseline.multiply(maxPercent)) > 0) {
            recordRejection(orderType);
            BigDecimal signedPercent =
                    price.subtract(baseline)
                            .multiply(ONE_HUNDRED)
                            .divide(baseline, 2, RoundingMode.HALF_UP);
            String sign = signedPercent.signum() > 0 ? "+" : "";
            String message =
                    "Order price "
                            + price.stripTrailingZeros().toPlainString()
                            + " deviates "
                            + sign
                            + signedPercent.toPlainString()
                            + "% from "
                            + baselineLabel
                            + " "
                            + baseline.stripTrailingZeros().toPlainString()
                            + " (max allowed: ±"
                            + maxPercent.stripTrailingZeros().toPlainString()
                            + "%)";
            throw new BusinessException(ErrorCode.CIRCUIT_BREAKER_TRIGGERED, message);
        }
    }

    private void recordRejection(OrderType orderType) {
        if (meterRegistry != null) {
            meterRegistry
                    .counter(REJECTED_COUNTER_NAME, TAG_ORDER_TYPE, orderType.name())
                    .increment();
        }
    }
}
