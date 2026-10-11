package com.cryptoexchange.gateway.filter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.cryptoexchange.gateway.error.ErrorResponseRenderer;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.core.Ordered;
import org.springframework.http.HttpStatus;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Mono;

class InternalEndpointBlockFilterTest {

    private InternalEndpointBlockFilter filter;
    private WebFilterChain chain;

    @BeforeEach
    void setUp() {
        filter = new InternalEndpointBlockFilter(new ErrorResponseRenderer(new ObjectMapper()));
        chain = mock(WebFilterChain.class);
        when(chain.filter(any())).thenReturn(Mono.empty());
    }

    @Test
    @DisplayName("Should have HIGHEST_PRECEDENCE + 2 order")
    void shouldHaveHighestPrecedence() {
        assertThat(filter.getOrder()).isEqualTo(Ordered.HIGHEST_PRECEDENCE + 2);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "/api/v1/auth/login",
                "/api/v1/wallet/transfers/internal",
                "/api/v1/market/stats/internal",
                "/api/v1/trading/orders/internal-audit"
            })
    @DisplayName("Should pass non-internal requests downstream")
    void shouldPassNonInternalRequests(String path) {
        MockServerWebExchange exchange =
                MockServerWebExchange.from(MockServerHttpRequest.get(path).build());

        filter.filter(exchange, chain).block();

        verify(chain).filter(exchange);
        assertThat(exchange.getResponse().getStatusCode()).isNull();
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "/internal/v1/wallets/reserve",
                "/api/v1/wallet/internal",
                "/api/v1/wallet/internal/",
                "/Internal/v1/wallets/reserve",
                "/internal;jsessionid=123/v1/wallets/reserve",
                "/api/v1/wallet/internal;matrix=val",
                "/api/v1/wallet/%69%6e%74%65%72%6e%61%6c/reserve",
                "/api/v1/wallet%2finternal%2freserve",
                "/api/v1/wallet%252finternal%252freserve",
                "/api/v1/wallet/../internal/test",
                "/api/v1/wallet/./internal",
                "//internal",
                "///internal/v1/wallets/reserve",
                "/api/v1/wallet//internal//reserve",
                "/api/v1/wallet\\internal\\reserve",
                "/api/v1/wallet%00internal"
            })
    @DisplayName("Should block internal paths and bypass attempts with 403 Forbidden")
    void shouldBlockInternalPaths(String path) {
        MockServerWebExchange exchange =
                MockServerWebExchange.from(MockServerHttpRequest.get(path).build());

        filter.filter(exchange, chain).block();

        verify(chain, never()).filter(exchange);
        assertThat(exchange.getResponse().getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
    }
}
