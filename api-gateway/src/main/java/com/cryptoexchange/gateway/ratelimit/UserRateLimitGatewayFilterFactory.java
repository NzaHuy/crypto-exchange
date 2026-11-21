package com.cryptoexchange.gateway.ratelimit;

import com.cryptoexchange.common.constant.HeaderConstants;
import com.cryptoexchange.common.enums.ErrorCode;
import com.cryptoexchange.gateway.error.ErrorResponseRenderer;
import com.cryptoexchange.gateway.ratelimit.GatewayRateLimitProperties.TokenBucketLimit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.cloud.gateway.filter.GatewayFilter;
import org.springframework.cloud.gateway.filter.factory.AbstractGatewayFilterFactory;
import org.springframework.cloud.gateway.filter.ratelimit.KeyResolver;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

/**
 * Spring Cloud Gateway filter factory enforcing per-user token bucket rate limiting on
 * authenticated endpoints. Resolves user identity via UserKeyResolver (from verified X-User-Id
 * header injected by JwtGatekeeperFilter). Enforces Fail-Secure: rejects missing X-User-Id with
 * HTTP 401 Unauthorized. Enforces Hybrid Fail-Safe: orders fail closed (HTTP 503) on Redis error,
 * general queries fail open. Injects standard X-RateLimit headers and renders RFC 7807
 * ApiErrorResponse upon quota exhaustion.
 */
@Component
public class UserRateLimitGatewayFilterFactory
        extends AbstractGatewayFilterFactory<UserRateLimitGatewayFilterFactory.Config> {

    private static final Logger log =
            LoggerFactory.getLogger(UserRateLimitGatewayFilterFactory.class);

    private final UserRateLimiter rateLimiter;
    private final KeyResolver userKeyResolver;
    private final ErrorResponseRenderer errorResponseRenderer;

    public UserRateLimitGatewayFilterFactory(
            UserRateLimiter rateLimiter,
            @Qualifier("userKeyResolver") KeyResolver userKeyResolver,
            ErrorResponseRenderer errorResponseRenderer) {
        super(Config.class);
        this.rateLimiter = rateLimiter;
        this.userKeyResolver = userKeyResolver;
        this.errorResponseRenderer = errorResponseRenderer;
    }

    public GatewayFilter apply(RateLimitAction action, TokenBucketLimit limit, boolean failClosed) {
        return apply(new Config(action, limit, failClosed));
    }

    @Override
    public GatewayFilter apply(Config config) {
        return (exchange, chain) -> {
            // Bypass CORS preflight OPTIONS requests without consuming quota per ADR 0014 and ADR
            // 0025
            if (exchange.getRequest().getMethod() == HttpMethod.OPTIONS) {
                return chain.filter(exchange);
            }

            return userKeyResolver
                    .resolve(exchange)
                    .defaultIfEmpty("")
                    .flatMap(
                            userId -> {
                                if (userId.isEmpty()) {
                                    log.warn(
                                            "Missing or empty X-User-Id on authenticated rate-limited path: {}",
                                            exchange.getRequest().getPath().value());
                                    return errorResponseRenderer.render(
                                            exchange,
                                            HttpStatus.UNAUTHORIZED,
                                            ErrorCode.UNAUTHORIZED,
                                            "Authentication required");
                                }

                                return rateLimiter
                                        .tryAcquire(
                                                config.action(),
                                                userId,
                                                config.limit(),
                                                config.failClosed())
                                        .flatMap(
                                                result -> {
                                                    HttpHeaders headers =
                                                            exchange.getResponse().getHeaders();
                                                    headers.set(
                                                            HeaderConstants.X_RATE_LIMIT_LIMIT,
                                                            String.valueOf(result.limit()));
                                                    headers.set(
                                                            HeaderConstants.X_RATE_LIMIT_REMAINING,
                                                            String.valueOf(result.remaining()));
                                                    headers.set(
                                                            HeaderConstants.X_RATE_LIMIT_RESET,
                                                            String.valueOf(
                                                                    result
                                                                            .resetTimeEpochSeconds()));

                                                    if (result.allowed()) {
                                                        return chain.filter(exchange);
                                                    }

                                                    if (result.retryAfterSeconds() > 0) {
                                                        headers.set(
                                                                HttpHeaders.RETRY_AFTER,
                                                                String.valueOf(
                                                                        result
                                                                                .retryAfterSeconds()));
                                                    }

                                                    return errorResponseRenderer.render(
                                                            exchange,
                                                            HttpStatus.TOO_MANY_REQUESTS,
                                                            ErrorCode.RATE_LIMIT_EXCEEDED,
                                                            "Rate limit exceeded. Please try again later.");
                                                })
                                        .onErrorResume(
                                                RedisRateLimiterException.class,
                                                ex ->
                                                        errorResponseRenderer.render(
                                                                exchange,
                                                                HttpStatus.SERVICE_UNAVAILABLE,
                                                                ErrorCode.SERVICE_UNAVAILABLE,
                                                                "Service is temporarily unavailable. Please try again later."));
                            });
        };
    }

    /** Configuration parameters for UserRateLimitGatewayFilterFactory. */
    public record Config(RateLimitAction action, TokenBucketLimit limit, boolean failClosed) {}
}
