package com.cryptoexchange.gateway.ratelimit;

import com.cryptoexchange.common.constant.HeaderConstants;
import com.cryptoexchange.common.enums.ErrorCode;
import com.cryptoexchange.gateway.error.ErrorResponseRenderer;
import com.cryptoexchange.gateway.ratelimit.GatewayRateLimitProperties.EndpointLimit;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.cloud.gateway.filter.GatewayFilter;
import org.springframework.cloud.gateway.filter.factory.AbstractGatewayFilterFactory;
import org.springframework.cloud.gateway.filter.ratelimit.KeyResolver;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

/**
 * Spring Cloud Gateway filter factory enforcing per-IP rate limiting on mutation requests. Renders
 * RFC 7807 ApiErrorResponse upon quota exhaustion and injects standard X-RateLimit headers.
 */
@Component
public class IpRateLimiterGatewayFilterFactory
        extends AbstractGatewayFilterFactory<IpRateLimiterGatewayFilterFactory.Config> {

    private final RedisSlidingWindowRateLimiter rateLimiter;
    private final KeyResolver keyResolver;
    private final ErrorResponseRenderer errorResponseRenderer;

    public IpRateLimiterGatewayFilterFactory(
            RedisSlidingWindowRateLimiter rateLimiter,
            @Qualifier("clientIpResolver") KeyResolver keyResolver,
            ErrorResponseRenderer errorResponseRenderer) {
        super(Config.class);
        this.rateLimiter = rateLimiter;
        this.keyResolver = keyResolver;
        this.errorResponseRenderer = errorResponseRenderer;
    }

    public GatewayFilter apply(RateLimitAction action, EndpointLimit endpointLimit) {
        return apply(new Config(action, endpointLimit));
    }

    @Override
    public GatewayFilter apply(Config config) {
        return (exchange, chain) -> {
            // Bypass CORS preflight OPTIONS requests without consuming quota per ADR 0014 and ADR
            // 0025
            if (exchange.getRequest().getMethod() == HttpMethod.OPTIONS) {
                return chain.filter(exchange);
            }

            return keyResolver
                    .resolve(exchange)
                    .flatMap(
                            clientIp ->
                                    rateLimiter.tryAcquire(
                                            config.action(), clientIp, config.endpointLimit()))
                    .flatMap(
                            result -> {
                                HttpHeaders headers = exchange.getResponse().getHeaders();
                                headers.set(
                                        HeaderConstants.X_RATE_LIMIT_LIMIT,
                                        String.valueOf(result.limit()));
                                headers.set(
                                        HeaderConstants.X_RATE_LIMIT_REMAINING,
                                        String.valueOf(result.remaining()));
                                headers.set(
                                        HeaderConstants.X_RATE_LIMIT_RESET,
                                        String.valueOf(result.resetTimeEpochSeconds()));

                                if (result.allowed()) {
                                    return chain.filter(exchange);
                                }

                                if (result.retryAfterSeconds() > 0) {
                                    headers.set(
                                            HttpHeaders.RETRY_AFTER,
                                            String.valueOf(result.retryAfterSeconds()));
                                }

                                return errorResponseRenderer.render(
                                        exchange,
                                        HttpStatus.TOO_MANY_REQUESTS,
                                        ErrorCode.RATE_LIMIT_EXCEEDED,
                                        "Rate limit exceeded. Please try again later.");
                            });
        };
    }

    /** Configuration parameters for IpRateLimiterGatewayFilterFactory. */
    public record Config(RateLimitAction action, EndpointLimit endpointLimit) {}
}
