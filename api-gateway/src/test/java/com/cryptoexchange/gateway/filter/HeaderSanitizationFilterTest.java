package com.cryptoexchange.gateway.filter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.cryptoexchange.common.constant.HeaderConstants;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.core.Ordered;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Mono;

class HeaderSanitizationFilterTest {

    private HeaderSanitizationFilter filter;
    private WebFilterChain chain;

    @BeforeEach
    void setUp() {
        filter = new HeaderSanitizationFilter();
        chain = mock(WebFilterChain.class);
        when(chain.filter(any())).thenReturn(Mono.empty());
    }

    @Test
    @DisplayName("Should have HIGHEST_PRECEDENCE + 1 order")
    void shouldHaveHighestPrecedencePlusOne() {
        assertThat(filter.getOrder()).isEqualTo(Ordered.HIGHEST_PRECEDENCE + 1);
    }

    @Test
    @DisplayName("Should strip incoming X-User-Id and X-User-Role headers from request")
    void shouldStripSpoofedIdentityHeaders() {
        MockServerWebExchange exchange =
                MockServerWebExchange.from(
                        MockServerHttpRequest.get("/api/v1/wallet/balances")
                                .header(
                                        HeaderConstants.X_USER_ID,
                                        "11111111-1111-1111-1111-111111111111")
                                .header(HeaderConstants.X_USER_ROLE, "ADMIN")
                                .header("X-Legit-Header", "allowed-value")
                                .build());

        filter.filter(exchange, chain).block();

        ArgumentCaptor<ServerWebExchange> captor = ArgumentCaptor.forClass(ServerWebExchange.class);
        verify(chain).filter(captor.capture());

        ServerWebExchange captured = captor.getValue();
        assertThat(captured.getRequest().getHeaders().containsKey(HeaderConstants.X_USER_ID))
                .isFalse();
        assertThat(captured.getRequest().getHeaders().containsKey(HeaderConstants.X_USER_ROLE))
                .isFalse();
        assertThat(captured.getRequest().getHeaders().getFirst("X-Legit-Header"))
                .isEqualTo("allowed-value");
    }

    @Test
    @DisplayName("Should strip reverse proxy override headers from incoming request")
    void shouldStripReverseProxyOverrideHeaders() {
        MockServerWebExchange exchange =
                MockServerWebExchange.from(
                        MockServerHttpRequest.get("/api/v1/market/ticker")
                                .header(HeaderSanitizationFilter.X_ORIGINAL_URL, "/internal/secret")
                                .header(HeaderSanitizationFilter.X_REWRITE_URL, "/internal/secret")
                                .header(HeaderSanitizationFilter.X_FORWARDED_PREFIX, "/internal")
                                .build());

        filter.filter(exchange, chain).block();

        ArgumentCaptor<ServerWebExchange> captor = ArgumentCaptor.forClass(ServerWebExchange.class);
        verify(chain).filter(captor.capture());

        ServerWebExchange captured = captor.getValue();
        assertThat(
                        captured.getRequest()
                                .getHeaders()
                                .containsKey(HeaderSanitizationFilter.X_ORIGINAL_URL))
                .isFalse();
        assertThat(
                        captured.getRequest()
                                .getHeaders()
                                .containsKey(HeaderSanitizationFilter.X_REWRITE_URL))
                .isFalse();
        assertThat(
                        captured.getRequest()
                                .getHeaders()
                                .containsKey(HeaderSanitizationFilter.X_FORWARDED_PREFIX))
                .isFalse();
    }

    @Test
    @DisplayName("Should pass request without identity headers unchanged")
    void shouldPassCleanRequestUnchanged() {
        MockServerWebExchange exchange =
                MockServerWebExchange.from(
                        MockServerHttpRequest.get("/api/v1/market/ticker").build());

        filter.filter(exchange, chain).block();

        verify(chain).filter(exchange);
    }
}
