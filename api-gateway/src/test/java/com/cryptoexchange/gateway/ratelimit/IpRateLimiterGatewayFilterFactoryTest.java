package com.cryptoexchange.gateway.ratelimit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.cryptoexchange.common.constant.HeaderConstants;
import com.cryptoexchange.gateway.error.ErrorResponseRenderer;
import com.cryptoexchange.gateway.ratelimit.GatewayRateLimitProperties.EndpointLimit;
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

class IpRateLimiterGatewayFilterFactoryTest {

    private RedisSlidingWindowRateLimiter rateLimiter;
    private KeyResolver keyResolver;
    private ErrorResponseRenderer errorResponseRenderer;
    private IpRateLimiterGatewayFilterFactory factory;
    private GatewayFilterChain chain;

    @BeforeEach
    void setUp() {
        rateLimiter = mock(RedisSlidingWindowRateLimiter.class);
        keyResolver = mock(KeyResolver.class);
        errorResponseRenderer = new ErrorResponseRenderer(new ObjectMapper());
        factory =
                new IpRateLimiterGatewayFilterFactory(
                        rateLimiter, keyResolver, errorResponseRenderer);

        chain = mock(GatewayFilterChain.class);
        when(chain.filter(any())).thenReturn(Mono.empty());
    }

    private static final EndpointLimit TEST_LIMIT = new EndpointLimit(5, 60);

    @Test
    @DisplayName("Should bypass OPTIONS preflight requests without checking rate limit")
    void apply_optionsRequest_bypassesRateLimiter() {
        GatewayFilter filter = factory.apply(RateLimitAction.LOGIN, TEST_LIMIT);
        MockServerWebExchange exchange =
                MockServerWebExchange.from(
                        MockServerHttpRequest.method(HttpMethod.OPTIONS, "/api/v1/auth/login")
                                .build());

        filter.filter(exchange, chain).block();

        verify(chain).filter(exchange);
        verify(rateLimiter, never()).tryAcquire(any(), any(), any());
    }

    @Test
    @DisplayName("Should allow POST request when quota is available and set rate limit headers")
    void apply_allowedPost_setsHeadersAndForwardsDownstream() {
        GatewayFilter filter = factory.apply(RateLimitAction.LOGIN, TEST_LIMIT);
        MockServerWebExchange exchange =
                MockServerWebExchange.from(
                        MockServerHttpRequest.post("/api/v1/auth/login").build());

        when(keyResolver.resolve(exchange)).thenReturn(Mono.just("192.168.1.50"));
        when(rateLimiter.tryAcquire(RateLimitAction.LOGIN, "192.168.1.50", TEST_LIMIT))
                .thenReturn(Mono.just(new RateLimitResult(true, 5, 4, 1730000060L, 0)));

        filter.filter(exchange, chain).block();

        verify(chain).filter(exchange);
        assertThat(exchange.getResponse().getHeaders().getFirst(HeaderConstants.X_RATE_LIMIT_LIMIT))
                .isEqualTo("5");
        assertThat(
                        exchange.getResponse()
                                .getHeaders()
                                .getFirst(HeaderConstants.X_RATE_LIMIT_REMAINING))
                .isEqualTo("4");
        assertThat(exchange.getResponse().getHeaders().getFirst(HeaderConstants.X_RATE_LIMIT_RESET))
                .isEqualTo("1730000060");
    }

    @Test
    @DisplayName(
            "Should reject POST request with 429 when quota is exhausted and render ApiErrorResponse")
    void apply_exhaustedPost_rejectsWith429AndHeaders() {
        GatewayFilter filter = factory.apply(RateLimitAction.LOGIN, TEST_LIMIT);
        MockServerWebExchange exchange =
                MockServerWebExchange.from(
                        MockServerHttpRequest.post("/api/v1/auth/login").build());

        when(keyResolver.resolve(exchange)).thenReturn(Mono.just("192.168.1.50"));
        when(rateLimiter.tryAcquire(RateLimitAction.LOGIN, "192.168.1.50", TEST_LIMIT))
                .thenReturn(Mono.just(new RateLimitResult(false, 5, 0, 1730000060L, 30)));

        filter.filter(exchange, chain).block();

        verify(chain, never()).filter(exchange);
        assertThat(exchange.getResponse().getStatusCode()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
        assertThat(exchange.getResponse().getHeaders().getContentType())
                .isEqualTo(MediaType.APPLICATION_JSON);
        assertThat(exchange.getResponse().getHeaders().getFirst(HeaderConstants.X_RATE_LIMIT_LIMIT))
                .isEqualTo("5");
        assertThat(
                        exchange.getResponse()
                                .getHeaders()
                                .getFirst(HeaderConstants.X_RATE_LIMIT_REMAINING))
                .isEqualTo("0");
        assertThat(exchange.getResponse().getHeaders().getFirst(HeaderConstants.X_RATE_LIMIT_RESET))
                .isEqualTo("1730000060");
        assertThat(exchange.getResponse().getHeaders().getFirst(HttpHeaders.RETRY_AFTER))
                .isEqualTo("30");
    }

    @Test
    @DisplayName("Should evaluate rate limit on non-OPTIONS requests such as GET")
    void apply_nonOptionsRequest_evaluatesRateLimiter() {
        GatewayFilter filter = factory.apply(RateLimitAction.LOGIN, TEST_LIMIT);
        MockServerWebExchange exchange =
                MockServerWebExchange.from(MockServerHttpRequest.get("/api/v1/auth/login").build());

        when(keyResolver.resolve(exchange)).thenReturn(Mono.just("192.168.1.50"));
        when(rateLimiter.tryAcquire(RateLimitAction.LOGIN, "192.168.1.50", TEST_LIMIT))
                .thenReturn(Mono.just(new RateLimitResult(true, 5, 4, 1730000060L, 0)));

        filter.filter(exchange, chain).block();

        verify(chain).filter(exchange);
        verify(rateLimiter).tryAcquire(RateLimitAction.LOGIN, "192.168.1.50", TEST_LIMIT);
    }

    @Test
    @DisplayName("Should configure filter via Config record instance")
    void apply_withConfigRecord_configuresFilterCorrectly() {
        GatewayFilter filter =
                factory.apply(
                        new IpRateLimiterGatewayFilterFactory.Config(
                                RateLimitAction.LOGIN, TEST_LIMIT));
        MockServerWebExchange exchange =
                MockServerWebExchange.from(
                        MockServerHttpRequest.post("/api/v1/auth/login").build());

        when(keyResolver.resolve(exchange)).thenReturn(Mono.just("192.168.1.50"));
        when(rateLimiter.tryAcquire(RateLimitAction.LOGIN, "192.168.1.50", TEST_LIMIT))
                .thenReturn(Mono.just(new RateLimitResult(true, 5, 4, 1730000060L, 0)));

        filter.filter(exchange, chain).block();

        verify(chain).filter(exchange);
        verify(rateLimiter).tryAcquire(RateLimitAction.LOGIN, "192.168.1.50", TEST_LIMIT);
    }
}
