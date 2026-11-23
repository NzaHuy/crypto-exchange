package com.cryptoexchange.gateway.ratelimit;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.InetSocketAddress;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;

class ClientIpResolverTest {

    private static ClientIpResolver createResolver(List<String> trustedProxies) {
        return new ClientIpResolver(
                new GatewayRateLimitProperties(true, null, null, trustedProxies));
    }

    @Test
    @DisplayName("Should return remote socket address when no trusted proxies are configured")
    void resolveClientIp_withoutTrustedProxies_returnsSocketAddress() {
        ClientIpResolver resolver = createResolver(List.of());

        MockServerHttpRequest request =
                MockServerHttpRequest.post("/api/v1/auth/login")
                        .remoteAddress(new InetSocketAddress("192.168.1.100", 54321))
                        .header("X-Forwarded-For", "10.0.0.1, 172.16.0.1")
                        .build();
        MockServerWebExchange exchange = MockServerWebExchange.from(request);

        String clientIp = resolver.resolveClientIp(exchange);
        assertThat(clientIp).isEqualTo("192.168.1.100");
    }

    @Test
    @DisplayName("Should ignore spoofed X-Forwarded-For if remote address is untrusted")
    void resolveClientIp_withUntrustedRemote_ignoresXForwardedFor() {
        ClientIpResolver resolver = createResolver(List.of("127.0.0.1", "10.0.0.2"));

        MockServerHttpRequest request =
                MockServerHttpRequest.post("/api/v1/auth/login")
                        .remoteAddress(new InetSocketAddress("203.0.113.5", 54321))
                        .header("X-Forwarded-For", "1.2.3.4")
                        .build();
        MockServerWebExchange exchange = MockServerWebExchange.from(request);

        String clientIp = resolver.resolveClientIp(exchange);
        assertThat(clientIp).isEqualTo("203.0.113.5");
    }

    @Test
    @DisplayName(
            "Should extract client IP from X-Forwarded-For when remote address is a trusted proxy")
    void resolveClientIp_withTrustedProxy_extractsClientIpFromXForwardedFor() {
        ClientIpResolver resolver = createResolver(List.of("127.0.0.1", "10.0.0.2"));

        MockServerHttpRequest request =
                MockServerHttpRequest.post("/api/v1/auth/login")
                        .remoteAddress(new InetSocketAddress("10.0.0.2", 54321))
                        .header("X-Forwarded-For", "203.0.113.50, 10.0.0.2")
                        .build();
        MockServerWebExchange exchange = MockServerWebExchange.from(request);

        String clientIp = resolver.resolveClientIp(exchange);
        assertThat(clientIp).isEqualTo("203.0.113.50");
    }

    @Test
    @DisplayName(
            "Should ignore attacker spoofed prepended IP in X-Forwarded-For behind trusted proxy")
    void resolveClientIp_withSpoofedXForwardedForPrepended_ignoresSpoofedIp() {
        ClientIpResolver resolver = createResolver(List.of("127.0.0.1", "10.0.0.2"));

        MockServerHttpRequest request =
                MockServerHttpRequest.post("/api/v1/auth/login")
                        .remoteAddress(new InetSocketAddress("10.0.0.2", 54321))
                        .header("X-Forwarded-For", "1.1.1.1, 203.0.113.50, 10.0.0.2")
                        .build();
        MockServerWebExchange exchange = MockServerWebExchange.from(request);

        String clientIp = resolver.resolveClientIp(exchange);
        assertThat(clientIp).isEqualTo("203.0.113.50");
    }

    @Test
    @DisplayName("Should extract single client IP from X-Forwarded-For when behind trusted proxy")
    void resolveClientIp_withSingleIpInXForwardedFor_extractsIp() {
        ClientIpResolver resolver = createResolver(List.of("127.0.0.1"));

        MockServerHttpRequest request =
                MockServerHttpRequest.post("/api/v1/auth/login")
                        .remoteAddress(new InetSocketAddress("127.0.0.1", 54321))
                        .header("X-Forwarded-For", "198.51.100.25")
                        .build();
        MockServerWebExchange exchange = MockServerWebExchange.from(request);

        String clientIp = resolver.resolveClientIp(exchange);
        assertThat(clientIp).isEqualTo("198.51.100.25");
    }

    @Test
    @DisplayName("Should extract client IP and strip ephemeral port from X-Forwarded-For")
    void resolveClientIp_withPortInXForwardedFor_stripsPort() {
        ClientIpResolver resolver = createResolver(List.of("127.0.0.1"));

        MockServerHttpRequest request =
                MockServerHttpRequest.post("/api/v1/auth/login")
                        .remoteAddress(new InetSocketAddress("127.0.0.1", 54321))
                        .header("X-Forwarded-For", "198.51.100.25:54321")
                        .build();
        MockServerWebExchange exchange = MockServerWebExchange.from(request);

        String clientIp = resolver.resolveClientIp(exchange);
        assertThat(clientIp).isEqualTo("198.51.100.25");
    }

    @Test
    @DisplayName("Should extract bracketed IPv6 with port from X-Forwarded-For and normalize")
    void resolveClientIp_withBracketedIpv6InXForwardedFor_stripsBracketsAndPort() {
        ClientIpResolver resolver = createResolver(List.of("127.0.0.1"));

        MockServerHttpRequest request =
                MockServerHttpRequest.post("/api/v1/auth/login")
                        .remoteAddress(new InetSocketAddress("127.0.0.1", 54321))
                        .header("X-Forwarded-For", "[2001:db8::1]:8080")
                        .build();
        MockServerWebExchange exchange = MockServerWebExchange.from(request);

        String clientIp = resolver.resolveClientIp(exchange);
        assertThat(clientIp).isEqualTo("2001:db8::1");
    }

    @Test
    @DisplayName("Should implement Spring Cloud Gateway KeyResolver reactive contract")
    void resolve_asKeyResolver_returnsMonoWithClientIp() {
        ClientIpResolver resolver = createResolver(List.of());

        MockServerHttpRequest request =
                MockServerHttpRequest.post("/api/v1/auth/login")
                        .remoteAddress(new InetSocketAddress("192.168.1.100", 54321))
                        .build();
        MockServerWebExchange exchange = MockServerWebExchange.from(request);

        String resolvedIp = resolver.resolve(exchange).block();
        assertThat(resolvedIp).isEqualTo("192.168.1.100");
    }

    @Test
    @DisplayName("Should fallback to unknown when remote address is null and no headers")
    void resolveClientIp_nullRemoteAddress_returnsUnknown() {
        ClientIpResolver resolver = createResolver(List.of());

        MockServerHttpRequest request = MockServerHttpRequest.post("/api/v1/auth/login").build();
        MockServerWebExchange exchange = MockServerWebExchange.from(request);

        String clientIp = resolver.resolveClientIp(exchange);
        assertThat(clientIp).isEqualTo("unknown");
    }

    @Test
    @DisplayName("cleanIp should handle various IP formats, ports, and edge cases")
    void cleanIp_variousFormats_handlesGracefully() {
        assertThat(ClientIpResolver.cleanIp(null)).isNull();
        assertThat(ClientIpResolver.cleanIp("   ")).isNull();
        assertThat(ClientIpResolver.cleanIp("192.168.1.1")).isEqualTo("192.168.1.1");
        assertThat(ClientIpResolver.cleanIp("  192.168.1.1:8080  ")).isEqualTo("192.168.1.1");
        assertThat(ClientIpResolver.cleanIp("[2001:db8::1]:443")).isEqualTo("2001:db8::1");
        assertThat(ClientIpResolver.cleanIp("[::1]")).isEqualTo("::1");
        assertThat(ClientIpResolver.cleanIp("2001:db8::1")).isEqualTo("2001:db8::1");
        assertThat(ClientIpResolver.cleanIp("::ffff:127.0.0.1")).isEqualTo("127.0.0.1");
        assertThat(ClientIpResolver.cleanIp("[::ffff:127.0.0.1]:8080")).isEqualTo("127.0.0.1");
    }

    @Test
    @DisplayName(
            "Should recognize IPv4-mapped IPv6 trusted proxy address and extract real client IP")
    void resolveClientIp_withIpv4MappedIpv6TrustedProxy_extractsClientIp() {
        ClientIpResolver resolver = createResolver(List.of("127.0.0.1"));

        MockServerHttpRequest request =
                MockServerHttpRequest.post("/api/v1/auth/login")
                        .remoteAddress(new InetSocketAddress("::ffff:127.0.0.1", 54321))
                        .header("X-Forwarded-For", "203.0.113.195, 127.0.0.1")
                        .build();
        MockServerWebExchange exchange = MockServerWebExchange.from(request);

        String clientIp = resolver.resolveClientIp(exchange);
        assertThat(clientIp).isEqualTo("203.0.113.195");
    }

    @Test
    @DisplayName(
            "Should parse multiple X-Forwarded-For header lines in reverse order to prevent spoofing")
    void resolveClientIp_withMultipleXForwardedForHeaders_parsesInReverse() {
        ClientIpResolver resolver = createResolver(List.of("127.0.0.1", "10.0.0.2"));

        MockServerHttpRequest request =
                MockServerHttpRequest.post("/api/v1/auth/login")
                        .remoteAddress(new InetSocketAddress("10.0.0.2", 54321))
                        .header("X-Forwarded-For", "1.1.1.1")
                        .header("X-Forwarded-For", "203.0.113.50, 10.0.0.2")
                        .build();
        MockServerWebExchange exchange = MockServerWebExchange.from(request);

        String clientIp = resolver.resolveClientIp(exchange);
        assertThat(clientIp).isEqualTo("203.0.113.50");
    }

    @Test
    @DisplayName(
            "Should resolve host string when remote address is unresolved (getAddress is null)")
    void resolveClientIp_unresolvedRemoteAddress_usesHostString() {
        ClientIpResolver resolver = createResolver(List.of());

        MockServerHttpRequest request =
                MockServerHttpRequest.post("/api/v1/auth/login")
                        .remoteAddress(InetSocketAddress.createUnresolved("198.51.100.25", 54321))
                        .build();
        MockServerWebExchange exchange = MockServerWebExchange.from(request);

        String clientIp = resolver.resolveClientIp(exchange);
        assertThat(clientIp).isEqualTo("198.51.100.25");
    }
}
