package com.cryptoexchange.trading.config;

import java.math.BigDecimal;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Configuration properties for the order price protection circuit breaker.
 *
 * @param enabled operational kill-switch (default {@code true})
 * @param maxDeviationPercent maximum allowed price deviation percentage (default {@code 10})
 * @param maxAge maximum allowed age of cached reference prices before failing closed (default 60s)
 */
@ConfigurationProperties(prefix = "trading.price-protection")
public record PriceProtectionProperties(
        Boolean enabled, BigDecimal maxDeviationPercent, Duration maxAge) {

    private static final BigDecimal DEFAULT_MAX_DEVIATION_PERCENT = BigDecimal.TEN;
    private static final Duration DEFAULT_MAX_AGE = Duration.ofSeconds(60);

    public PriceProtectionProperties {
        if (enabled == null) {
            enabled = Boolean.TRUE;
        }
        if (maxDeviationPercent == null) {
            maxDeviationPercent = DEFAULT_MAX_DEVIATION_PERCENT;
        }
        if (maxDeviationPercent.compareTo(BigDecimal.ZERO) <= 0) {
            throw new IllegalArgumentException(
                    "trading.price-protection.max-deviation-percent must be positive");
        }
        if (maxAge == null) {
            maxAge = DEFAULT_MAX_AGE;
        }
        if (maxAge.isNegative() || maxAge.isZero()) {
            throw new IllegalArgumentException("trading.price-protection.max-age must be positive");
        }
    }
}
