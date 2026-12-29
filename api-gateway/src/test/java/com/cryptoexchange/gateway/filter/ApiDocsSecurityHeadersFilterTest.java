package com.cryptoexchange.gateway.filter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

import java.net.URI;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.core.Ordered;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilterChain;

@ExtendWith(MockitoExtension.class)
class ApiDocsSecurityHeadersFilterTest {

    @Mock private WebFilterChain chain;

    private final ApiDocsSecurityHeadersFilter filter = new ApiDocsSecurityHeadersFilter();

    private HttpHeaders executeFilter(MockServerHttpRequest request, HttpStatus responseStatus) {
        MockServerWebExchange exchange = MockServerWebExchange.from(request);
        when(chain.filter(any(ServerWebExchange.class)))
                .thenAnswer(
                        inv -> {
                            exchange.getResponse().setStatusCode(responseStatus);
                            return exchange.getResponse().setComplete();
                        });
        filter.filter(exchange, chain).block();
        return exchange.getResponse().getHeaders();
    }

    @Test
    @DisplayName("Filter order should be HIGHEST_PRECEDENCE + 5")
    void shouldHaveExpectedFilterOrder() {
        assertThat(filter.getOrder()).isEqualTo(Ordered.HIGHEST_PRECEDENCE + 5);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "/docs",
                "/docs/",
                "/v3/api-docs/auth",
                "/v3/api-docs/trading",
                "/v3/api-docs/wallet",
                "/v3/api-docs/market-data"
            })
    @DisplayName(
            "Should set strict defensive headers and no-store caching on Scalar HTML and proxied OpenAPI spec routes")
    void shouldSetDefensiveHeadersAndNoStoreOnHtmlAndSpecPaths(String path) {
        HttpHeaders headers = executeFilter(MockServerHttpRequest.get(path).build(), HttpStatus.OK);

        assertThat(headers.getFirst("X-Content-Type-Options")).isEqualTo("nosniff");
        assertThat(headers.getFirst("X-Frame-Options")).isEqualTo("DENY");
        assertThat(headers.getFirst("Referrer-Policy")).isEqualTo("no-referrer");
        assertThat(headers.getFirst(HttpHeaders.CACHE_CONTROL)).isEqualTo("no-store");
    }

    @Test
    @DisplayName("Should set defensive headers and 1-hour cache on 200 OK self-hosted scalar.js")
    void shouldSetDefensiveHeadersAndCacheOnScalarJs() {
        HttpHeaders headers =
                executeFilter(MockServerHttpRequest.get("/docs/scalar.js").build(), HttpStatus.OK);

        assertThat(headers.getFirst("X-Content-Type-Options")).isEqualTo("nosniff");
        assertThat(headers.getFirst("X-Frame-Options")).isEqualTo("DENY");
        assertThat(headers.getFirst("Referrer-Policy")).isEqualTo("no-referrer");
        assertThat(headers.getFirst(HttpHeaders.CACHE_CONTROL)).isEqualTo("public, max-age=3600");
    }

    @Test
    @DisplayName("Should set Cache-Control no-store on non-2xx responses for /docs/scalar.js")
    void shouldNotCacheErrorResponsesForScalarJs() {
        HttpHeaders headers =
                executeFilter(
                        MockServerHttpRequest.get("/docs/scalar.js").build(),
                        HttpStatus.INTERNAL_SERVER_ERROR);

        assertThat(headers.getFirst("X-Content-Type-Options")).isEqualTo("nosniff");
        assertThat(headers.getFirst("X-Frame-Options")).isEqualTo("DENY");
        assertThat(headers.getFirst("Referrer-Policy")).isEqualTo("no-referrer");
        assertThat(headers.getFirst(HttpHeaders.CACHE_CONTROL)).isEqualTo("no-store");
    }

    @ParameterizedTest
    @ValueSource(strings = {"/api/v1/market/ticker", "/docs/./scalar.js", "/v3/api-docs//auth"})
    @DisplayName("Should not modify headers on non-docs or non-canonical routes")
    void shouldPassThroughNonDocsAndNonCanonicalRoutesWithoutAddingHeaders(String path) {
        HttpHeaders headers =
                executeFilter(
                        MockServerHttpRequest.method(HttpMethod.GET, URI.create(path)).build(),
                        HttpStatus.OK);

        assertThat(headers.getFirst("X-Content-Type-Options")).isNull();
        assertThat(headers.getFirst("X-Frame-Options")).isNull();
        assertThat(headers.getFirst("Referrer-Policy")).isNull();
        assertThat(headers.getFirst(HttpHeaders.CACHE_CONTROL)).isNull();
    }

    @Test
    @DisplayName("Should not modify headers on non-GET requests to docs paths")
    void shouldPassThroughNonGetRequestsWithoutAddingHeaders() {
        HttpHeaders headers =
                executeFilter(
                        MockServerHttpRequest.post("/docs").build(), HttpStatus.METHOD_NOT_ALLOWED);

        assertThat(headers.getFirst("X-Content-Type-Options")).isNull();
        assertThat(headers.getFirst(HttpHeaders.CACHE_CONTROL)).isNull();
    }
}
