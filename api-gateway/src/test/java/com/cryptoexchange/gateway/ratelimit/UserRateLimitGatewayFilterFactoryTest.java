package com.cryptoexchange.gateway.ratelimit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.cryptoexchange.common.constant.HeaderConstants;
import com.cryptoexchange.gateway.error.ErrorResponseRenderer;
import com.cryptoexchange.gateway.ratelimit.GatewayRateLimitProperties.TokenBucketLimit;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.cloud.gateway.filter.GatewayFilter;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.ratelimit.KeyResolver;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import reactor.core.publisher.Mono;

class UserRateLimitGatewayFilterFactoryTest {

    private UserRateLimiter rateLimiter;
    private KeyResolver userKeyResolver;
    private ErrorResponseRenderer errorResponseRenderer;
    private UserRateLimitGatewayFilterFactory factory;
    private GatewayFilterChain chain;

    @BeforeEach
    void setUp() {
        rateLimiter = mock(UserRateLimiter.class);
        userKeyResolver = mock(KeyResolver.class);
        errorResponseRenderer = new ErrorResponseRenderer(new ObjectMapper());
        factory =
                new UserRateLimitGatewayFilterFactory(
                        rateLimiter, userKeyResolver, errorResponseRenderer);

        chain = mock(GatewayFilterChain.class);
        when(chain.filter(any())).thenReturn(Mono.empty());
    }

    private static final TokenBucketLimit ORDERS_LIMIT = new TokenBucketLimit(10, 10);

    @Test
    @DisplayName("Should bypass OPTIONS preflight requests without checking rate limit")
    void apply_optionsRequest_bypassesRateLimiter() {
        GatewayFilter filter = factory.apply(RateLimitAction.ORDERS, ORDERS_LIMIT, true);
        MockServerWebExchange exchange =
                MockServerWebExchange.from(
                        MockServerHttpRequest.method(HttpMethod.OPTIONS, "/api/v1/trading/orders")
                                .build());

        filter.filter(exchange, chain).block();

        verify(chain).filter(exchange);
        verify(rateLimiter, never()).tryAcquire(any(), any(), any(), any(Boolean.class));
    }

    @Test
    @DisplayName(
            "Should reject request with 401 Unauthorized when X-User-Id is missing (Fail-Secure)")
    void apply_missingUserId_rejectsWith401() {
        GatewayFilter filter = factory.apply(RateLimitAction.ORDERS, ORDERS_LIMIT, true);
        MockServerWebExchange exchange =
                MockServerWebExchange.from(
                        MockServerHttpRequest.post("/api/v1/trading/orders").build());

        when(userKeyResolver.resolve(exchange)).thenReturn(Mono.empty());

        filter.filter(exchange, chain).block();

        verify(chain, never()).filter(any());
        assertThat(exchange.getResponse().getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(exchange.getResponse().getHeaders().getContentType())
                .isEqualTo(MediaType.APPLICATION_JSON);
    }

    @Test
    @DisplayName(
            "Should allow request when quota is available and attach standard X-RateLimit headers")
    void apply_allowedRequest_setsHeadersAndForwardsDownstream() {
        GatewayFilter filter = factory.apply(RateLimitAction.ORDERS, ORDERS_LIMIT, true);
        MockServerWebExchange exchange =
                MockServerWebExchange.from(
                        MockServerHttpRequest.post("/api/v1/trading/orders")
                                .header(HeaderConstants.X_USER_ID, "user-uuid-1")
                                .build());

        when(userKeyResolver.resolve(exchange)).thenReturn(Mono.just("user-uuid-1"));
        when(rateLimiter.tryAcquire(RateLimitAction.ORDERS, "user-uuid-1", ORDERS_LIMIT, true))
                .thenReturn(Mono.just(new RateLimitResult(true, 10, 9, 1730000001L, 0)));

        filter.filter(exchange, chain).block();

        verify(chain).filter(exchange);
        assertThat(exchange.getResponse().getHeaders().getFirst(HeaderConstants.X_RATE_LIMIT_LIMIT))
                .isEqualTo("10");
        assertThat(
                        exchange.getResponse()
                                .getHeaders()
                                .getFirst(HeaderConstants.X_RATE_LIMIT_REMAINING))
                .isEqualTo("9");
        assertThat(exchange.getResponse().getHeaders().getFirst(HeaderConstants.X_RATE_LIMIT_RESET))
                .isEqualTo("1730000001");
    }

    @Test
    @DisplayName(
            "Should reject request with 429 when quota is exhausted and render ApiErrorResponse")
    void apply_exhaustedRequest_rejectsWith429AndHeaders() {
        GatewayFilter filter = factory.apply(RateLimitAction.ORDERS, ORDERS_LIMIT, true);
        MockServerWebExchange exchange =
                MockServerWebExchange.from(
                        MockServerHttpRequest.post("/api/v1/trading/orders")
                                .header(HeaderConstants.X_USER_ID, "user-uuid-1")
                                .build());

        when(userKeyResolver.resolve(exchange)).thenReturn(Mono.just("user-uuid-1"));
        when(rateLimiter.tryAcquire(RateLimitAction.ORDERS, "user-uuid-1", ORDERS_LIMIT, true))
                .thenReturn(Mono.just(new RateLimitResult(false, 10, 0, 1730000001L, 1)));

        filter.filter(exchange, chain).block();

        verify(chain, never()).filter(any());
        assertThat(exchange.getResponse().getStatusCode()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
        assertThat(exchange.getResponse().getHeaders().getFirst(HeaderConstants.X_RATE_LIMIT_LIMIT))
                .isEqualTo("10");
        assertThat(
                        exchange.getResponse()
                                .getHeaders()
                                .getFirst(HeaderConstants.X_RATE_LIMIT_REMAINING))
                .isEqualTo("0");
        assertThat(exchange.getResponse().getHeaders().getFirst(HeaderConstants.X_RATE_LIMIT_RESET))
                .isEqualTo("1730000001");
        assertThat(exchange.getResponse().getHeaders().getFirst(HttpHeaders.RETRY_AFTER))
                .isEqualTo("1");
    }

    @Test
    @DisplayName(
            "Should reject with 503 Service Unavailable when Redis fails on failClosed=true route")
    void apply_redisExceptionOnFailClosed_rejectsWith503() {
        GatewayFilter filter = factory.apply(RateLimitAction.ORDERS, ORDERS_LIMIT, true);
        MockServerWebExchange exchange =
                MockServerWebExchange.from(
                        MockServerHttpRequest.post("/api/v1/trading/orders")
                                .header(HeaderConstants.X_USER_ID, "user-uuid-1")
                                .build());

        when(userKeyResolver.resolve(exchange)).thenReturn(Mono.just("user-uuid-1"));
        when(rateLimiter.tryAcquire(RateLimitAction.ORDERS, "user-uuid-1", ORDERS_LIMIT, true))
                .thenReturn(
                        Mono.error(
                                new RedisRateLimiterException(
                                        "Redis down", new RuntimeException("connection refused"))));

        filter.filter(exchange, chain).block();

        verify(chain, never()).filter(any());
        assertThat(exchange.getResponse().getStatusCode())
                .isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
    }
}
