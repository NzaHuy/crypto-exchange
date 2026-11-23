package com.cryptoexchange.gateway.ratelimit;

import static org.assertj.core.api.Assertions.assertThat;

import com.cryptoexchange.common.constant.HeaderConstants;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.web.server.ServerWebExchange;

class UserKeyResolverTest {

    private UserKeyResolver keyResolver;

    @BeforeEach
    void setUp() {
        keyResolver = new UserKeyResolver();
    }

    @Test
    @DisplayName("Should resolve user ID when X-User-Id header is present")
    void resolve_withValidHeader_returnsUserId() {
        ServerWebExchange exchange =
                MockServerWebExchange.from(
                        MockServerHttpRequest.get("/api/v1/trading/orders")
                                .header(HeaderConstants.X_USER_ID, "user-uuid-1234")
                                .build());

        String userId = keyResolver.resolve(exchange).block();

        assertThat(userId).isEqualTo("user-uuid-1234");
    }

    @Test
    @DisplayName("Should return empty Mono when X-User-Id header is missing")
    void resolve_missingHeader_returnsEmptyMono() {
        ServerWebExchange exchange =
                MockServerWebExchange.from(
                        MockServerHttpRequest.get("/api/v1/trading/orders").build());

        String userId = keyResolver.resolve(exchange).block();

        assertThat(userId).isNull();
    }

    @Test
    @DisplayName("Should return empty Mono when X-User-Id header is blank")
    void resolve_blankHeader_returnsEmptyMono() {
        ServerWebExchange exchange =
                MockServerWebExchange.from(
                        MockServerHttpRequest.get("/api/v1/trading/orders")
                                .header(HeaderConstants.X_USER_ID, "   ")
                                .build());

        String userId = keyResolver.resolve(exchange).block();

        assertThat(userId).isNull();
    }

    @Test
    @DisplayName("Should trim whitespace around X-User-Id header value")
    void resolve_whitespaceHeader_returnsTrimmedUserId() {
        ServerWebExchange exchange =
                MockServerWebExchange.from(
                        MockServerHttpRequest.get("/api/v1/trading/orders")
                                .header(HeaderConstants.X_USER_ID, "  user-padded  ")
                                .build());

        String userId = keyResolver.resolve(exchange).block();

        assertThat(userId).isEqualTo("user-padded");
    }
}
