package com.cryptoexchange.gateway.filter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.cryptoexchange.common.constant.HeaderConstants;
import com.cryptoexchange.common.enums.ErrorCode;
import com.cryptoexchange.common.response.ApiErrorResponse;
import com.cryptoexchange.gateway.config.GatewayApiDocsProperties;
import com.cryptoexchange.gateway.config.GatewaySecurityProperties;
import com.cryptoexchange.gateway.error.ErrorResponseRenderer;
import com.cryptoexchange.gateway.security.GatewayJwtValidator;
import com.cryptoexchange.gateway.websocket.config.GatewayJwtProperties;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.jsonwebtoken.Jwts;
import java.net.URI;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PublicKey;
import java.time.Instant;
import java.util.Base64;
import java.util.Date;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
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
import reactor.core.publisher.Mono;

@ExtendWith(MockitoExtension.class)
class JwtGatekeeperFilterTest {

    private static KeyPair keyPair;
    private static KeyPair evilKeyPair;
    private static String publicKeyPem;

    @Mock private WebFilterChain chain;

    private ErrorResponseRenderer errorResponseRenderer;
    private GatewayJwtValidator jwtValidator;
    private GatewaySecurityProperties securityProperties;
    private JwtGatekeeperFilter filter;
    private JwtGatekeeperFilter apiDocsEnabledFilter;
    private ObjectMapper objectMapper;

    @BeforeAll
    static void generateKeys() throws Exception {
        KeyPairGenerator kpg = KeyPairGenerator.getInstance("RSA");
        kpg.initialize(2048);
        keyPair = kpg.generateKeyPair();
        evilKeyPair = kpg.generateKeyPair();
        publicKeyPem = toPem(keyPair.getPublic());
    }

    @BeforeEach
    void setUp() {
        objectMapper = new ObjectMapper();
        errorResponseRenderer = new ErrorResponseRenderer(objectMapper);
        jwtValidator =
                new GatewayJwtValidator(new GatewayJwtProperties(publicKeyPem, "crypto-exchange"));
        securityProperties =
                new GatewaySecurityProperties(
                        List.of(
                                "/api/v1/auth/login",
                                "/api/v1/auth/register",
                                "/api/v1/auth/refresh",
                                "/register",
                                "/refresh",
                                "/api/v1/market/**",
                                "/api/v1/trading/pairs/**",
                                "/ws",
                                "/actuator/**"));
        filter =
                new JwtGatekeeperFilter(
                        jwtValidator,
                        securityProperties,
                        new GatewayApiDocsProperties(false),
                        errorResponseRenderer);
        apiDocsEnabledFilter =
                new JwtGatekeeperFilter(
                        jwtValidator,
                        securityProperties,
                        new GatewayApiDocsProperties(true),
                        errorResponseRenderer);
    }

    @Test
    @DisplayName("Filter order should be HIGHEST_PRECEDENCE + 3")
    void shouldHaveExpectedFilterOrder() {
        assertThat(filter.getOrder()).isEqualTo(Ordered.HIGHEST_PRECEDENCE + 3);
    }

    @Test
    @DisplayName("Should bypass CORS preflight OPTIONS request on protected route without token")
    void shouldBypassCorsPreflightOptionsRequest() {
        MockServerHttpRequest request =
                MockServerHttpRequest.method(HttpMethod.OPTIONS, "/api/v1/wallet/balances").build();
        MockServerWebExchange exchange = MockServerWebExchange.from(request);
        when(chain.filter(any(ServerWebExchange.class))).thenReturn(Mono.empty());

        filter.filter(exchange, chain).block();

        verify(chain).filter(exchange);
        assertThat(exchange.getResponse().getStatusCode()).isNull();
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "/api/v1/auth/login",
                "/api/v1/auth/register",
                "/api/v1/auth/refresh",
                "/register",
                "/refresh",
                "/api/v1/market/trades?symbol=BTC_USDT",
                "/api/v1/trading/pairs/BTC_USDT",
                "/ws",
                "/actuator/health",
                "/actuator/prometheus"
            })
    @DisplayName("Should bypass configured whitelisted public endpoints without token")
    void shouldBypassWhitelistedPublicEndpointsWithoutToken(String publicPath) {
        MockServerHttpRequest request = MockServerHttpRequest.get(publicPath).build();
        MockServerWebExchange exchange = MockServerWebExchange.from(request);
        when(chain.filter(any(ServerWebExchange.class))).thenReturn(Mono.empty());

        filter.filter(exchange, chain).block();

        verify(chain).filter(exchange);
        assertThat(exchange.getResponse().getStatusCode()).isNull();
    }

    @Test
    @DisplayName(
            "Should reject path traversal bypass attempt targeting protected route via public prefix")
    void shouldRejectPathTraversalBypassAttempt() throws Exception {
        MockServerHttpRequest request =
                MockServerHttpRequest.get("/api/v1/market/../wallet/balances").build();
        MockServerWebExchange exchange = MockServerWebExchange.from(request);

        filter.filter(exchange, chain).block();

        verify(chain, never()).filter(any(ServerWebExchange.class));
        assertThat(exchange.getResponse().getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);

        String body = exchange.getResponse().getBodyAsString().block();
        ApiErrorResponse error = objectMapper.readValue(body, ApiErrorResponse.class);
        assertThat(error.code()).isEqualTo(ErrorCode.UNAUTHORIZED.name());
    }

    @Test
    @DisplayName("Should reject protected route when Authorization header is missing")
    void shouldRejectMissingAuthorizationHeader() throws Exception {
        MockServerHttpRequest request =
                MockServerHttpRequest.get("/api/v1/wallet/balances").build();
        MockServerWebExchange exchange = MockServerWebExchange.from(request);

        filter.filter(exchange, chain).block();

        verify(chain, never()).filter(any(ServerWebExchange.class));
        assertThat(exchange.getResponse().getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);

        String body = exchange.getResponse().getBodyAsString().block();
        ApiErrorResponse error = objectMapper.readValue(body, ApiErrorResponse.class);
        assertThat(error.code()).isEqualTo(ErrorCode.UNAUTHORIZED.name());
    }

    @Test
    @DisplayName("Should reject protected route when Authorization header is not Bearer")
    void shouldRejectNonBearerAuthorizationHeader() throws Exception {
        MockServerHttpRequest request =
                MockServerHttpRequest.get("/api/v1/wallet/balances")
                        .header(HttpHeaders.AUTHORIZATION, "Basic dXNlcjpwYXNz")
                        .build();
        MockServerWebExchange exchange = MockServerWebExchange.from(request);

        filter.filter(exchange, chain).block();

        verify(chain, never()).filter(any(ServerWebExchange.class));
        assertThat(exchange.getResponse().getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);

        String body = exchange.getResponse().getBodyAsString().block();
        ApiErrorResponse error = objectMapper.readValue(body, ApiErrorResponse.class);
        assertThat(error.code()).isEqualTo(ErrorCode.UNAUTHORIZED.name());
    }

    @Test
    @DisplayName("Should reject protected route when multiple Authorization headers are provided")
    void shouldRejectMultipleAuthorizationHeaders() throws Exception {
        MockServerHttpRequest request =
                MockServerHttpRequest.get("/api/v1/wallet/balances")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer token1")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer token2")
                        .build();
        MockServerWebExchange exchange = MockServerWebExchange.from(request);

        filter.filter(exchange, chain).block();

        verify(chain, never()).filter(any(ServerWebExchange.class));
        assertThat(exchange.getResponse().getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);

        String body = exchange.getResponse().getBodyAsString().block();
        ApiErrorResponse error = objectMapper.readValue(body, ApiErrorResponse.class);
        assertThat(error.code()).isEqualTo(ErrorCode.UNAUTHORIZED.name());
        assertThat(error.message()).isEqualTo("Authentication token required");
    }

    @Test
    @DisplayName("Should reject expired token with TOKEN_EXPIRED error code")
    void shouldRejectExpiredTokenWithTokenExpiredCode() throws Exception {
        Instant now = Instant.now();
        String expiredToken =
                Jwts.builder()
                        .issuer("crypto-exchange")
                        .subject(UUID.randomUUID().toString())
                        .claim("role", "ROLE_USER")
                        .claim("type", "ACCESS")
                        .issuedAt(Date.from(now.minusSeconds(1800)))
                        .expiration(Date.from(now.minusSeconds(100)))
                        .signWith(keyPair.getPrivate(), Jwts.SIG.RS256)
                        .compact();

        MockServerHttpRequest request =
                MockServerHttpRequest.get("/api/v1/wallet/balances")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + expiredToken)
                        .build();
        MockServerWebExchange exchange = MockServerWebExchange.from(request);

        filter.filter(exchange, chain).block();

        verify(chain, never()).filter(any(ServerWebExchange.class));
        assertThat(exchange.getResponse().getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);

        String body = exchange.getResponse().getBodyAsString().block();
        ApiErrorResponse error = objectMapper.readValue(body, ApiErrorResponse.class);
        assertThat(error.code()).isEqualTo(ErrorCode.TOKEN_EXPIRED.name());
    }

    @Test
    @DisplayName("Should reject forged signature with TOKEN_INVALID error code")
    void shouldRejectForgedTokenWithTokenInvalidCode() throws Exception {
        Instant now = Instant.now();
        String forgedToken =
                Jwts.builder()
                        .issuer("crypto-exchange")
                        .subject(UUID.randomUUID().toString())
                        .claim("role", "ROLE_USER")
                        .claim("type", "ACCESS")
                        .issuedAt(Date.from(now))
                        .expiration(Date.from(now.plusSeconds(900)))
                        .signWith(evilKeyPair.getPrivate(), Jwts.SIG.RS256)
                        .compact();

        MockServerHttpRequest request =
                MockServerHttpRequest.get("/api/v1/wallet/balances")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + forgedToken)
                        .build();
        MockServerWebExchange exchange = MockServerWebExchange.from(request);

        filter.filter(exchange, chain).block();

        verify(chain, never()).filter(any(ServerWebExchange.class));
        assertThat(exchange.getResponse().getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);

        String body = exchange.getResponse().getBodyAsString().block();
        ApiErrorResponse error = objectMapper.readValue(body, ApiErrorResponse.class);
        assertThat(error.code()).isEqualTo(ErrorCode.TOKEN_INVALID.name());
    }

    @Test
    @DisplayName("Should inject verified X-User-Id and X-User-Role downstream on valid token")
    void shouldInjectVerifiedHeadersOnValidToken() {
        String userId = UUID.randomUUID().toString();
        String role = "ROLE_ADMIN";
        Instant now = Instant.now();

        String validToken =
                Jwts.builder()
                        .issuer("crypto-exchange")
                        .subject(userId)
                        .claim("role", role)
                        .claim("type", "ACCESS")
                        .issuedAt(Date.from(now))
                        .expiration(Date.from(now.plusSeconds(900)))
                        .signWith(keyPair.getPrivate(), Jwts.SIG.RS256)
                        .compact();

        MockServerHttpRequest request =
                MockServerHttpRequest.get("/api/v1/wallet/balances")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + validToken)
                        .header(HeaderConstants.X_USER_ID, "attacker-spoofed-id")
                        .build();
        MockServerWebExchange exchange = MockServerWebExchange.from(request);

        ArgumentCaptor<ServerWebExchange> captor = ArgumentCaptor.forClass(ServerWebExchange.class);
        when(chain.filter(captor.capture())).thenReturn(Mono.empty());

        filter.filter(exchange, chain).block();

        ServerWebExchange captured = captor.getValue();
        HttpHeaders capturedHeaders = captured.getRequest().getHeaders();

        assertThat(capturedHeaders.getFirst(HeaderConstants.X_USER_ID)).isEqualTo(userId);
        assertThat(capturedHeaders.getFirst(HeaderConstants.X_USER_ROLE)).isEqualTo(role);
        assertThat(capturedHeaders.getFirst(HttpHeaders.AUTHORIZATION))
                .isEqualTo("Bearer " + validToken);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "/docs",
                "/docs/",
                "/docs/scalar.js",
                "/v3/api-docs/auth",
                "/v3/api-docs/trading",
                "/v3/api-docs/wallet",
                "/v3/api-docs/market-data"
            })
    @DisplayName("Should reject API docs paths without token when gateway.api-docs.enabled=false")
    void shouldRejectApiDocsPathsWhenApiDocsDisabled(String docsPath) throws Exception {
        MockServerHttpRequest request = MockServerHttpRequest.get(docsPath).build();
        MockServerWebExchange exchange = MockServerWebExchange.from(request);

        filter.filter(exchange, chain).block();

        verify(chain, never()).filter(any(ServerWebExchange.class));
        assertThat(exchange.getResponse().getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);

        String body = exchange.getResponse().getBodyAsString().block();
        ApiErrorResponse error = objectMapper.readValue(body, ApiErrorResponse.class);
        assertThat(error.code()).isEqualTo(ErrorCode.UNAUTHORIZED.name());
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "/docs",
                "/docs/",
                "/docs/scalar.js",
                "/v3/api-docs/auth",
                "/v3/api-docs/trading",
                "/v3/api-docs/wallet",
                "/v3/api-docs/market-data"
            })
    @DisplayName(
            "Should bypass exact GET API docs paths without token when gateway.api-docs.enabled=true")
    void shouldBypassExactGetApiDocsPathsWhenEnabled(String docsPath) {
        MockServerHttpRequest request = MockServerHttpRequest.get(docsPath).build();
        MockServerWebExchange exchange = MockServerWebExchange.from(request);
        when(chain.filter(any(ServerWebExchange.class))).thenReturn(Mono.empty());

        apiDocsEnabledFilter.filter(exchange, chain).block();

        verify(chain).filter(exchange);
        assertThat(exchange.getResponse().getStatusCode()).isNull();
    }

    @ParameterizedTest
    @CsvSource({
        "POST, /docs",
        "PUT, /docs",
        "DELETE, /docs/scalar.js",
        "HEAD, /docs",
        "POST, /v3/api-docs/auth",
        "PUT, /v3/api-docs/trading",
        "DELETE, /v3/api-docs/wallet",
        "PATCH, /v3/api-docs/market-data",
        "HEAD, /v3/api-docs/auth"
    })
    @DisplayName("Should reject non-GET requests to API docs paths without token even when enabled")
    void shouldRejectNonGetApiDocsRequestsWhenEnabled(String method, String docsPath) {
        MockServerHttpRequest request =
                MockServerHttpRequest.method(HttpMethod.valueOf(method), docsPath).build();
        MockServerWebExchange exchange = MockServerWebExchange.from(request);

        apiDocsEnabledFilter.filter(exchange, chain).block();

        verify(chain, never()).filter(any(ServerWebExchange.class));
        assertThat(exchange.getResponse().getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "/docs/other",
                "/docs/scalar.js/extra",
                "/v3/api-docs",
                "/v3/api-docs/",
                "/v3/api-docs/unknown",
                "/v3/api-docs/auth/",
                "/v3/api-docs/auth/extra",
                "/docs/../api/v1/wallet/balances",
                "/v3/api-docs/auth/../../api/v1/wallet/balances",
                "/v3/api-docs/auth;x=1",
                "/docs;x=1",
                "/v3/api-docs//auth",
                "/docs/./scalar.js",
                "/docs/%73calar.js"
            })
    @DisplayName(
            "Should reject non-exact subpaths, non-canonical variants, and traversal attempts on API docs even when enabled")
    void shouldRejectNonExactAndTraversalApiDocsPathsWhenEnabled(String path) {
        MockServerHttpRequest request =
                MockServerHttpRequest.method(HttpMethod.GET, URI.create(path)).build();
        MockServerWebExchange exchange = MockServerWebExchange.from(request);

        apiDocsEnabledFilter.filter(exchange, chain).block();

        verify(chain, never()).filter(any(ServerWebExchange.class));
        assertThat(exchange.getResponse().getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    private static String toPem(PublicKey key) {
        return "-----BEGIN PUBLIC KEY-----\n"
                + Base64.getMimeEncoder(64, new byte[] {'\n'}).encodeToString(key.getEncoded())
                + "\n-----END PUBLIC KEY-----";
    }
}
