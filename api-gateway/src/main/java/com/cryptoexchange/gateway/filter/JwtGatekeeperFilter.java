package com.cryptoexchange.gateway.filter;

import com.cryptoexchange.common.constant.HeaderConstants;
import com.cryptoexchange.common.enums.ErrorCode;
import com.cryptoexchange.gateway.config.ApiDocsPaths;
import com.cryptoexchange.gateway.config.GatewayApiDocsProperties;
import com.cryptoexchange.gateway.config.GatewaySecurityProperties;
import com.cryptoexchange.gateway.error.ErrorResponseRenderer;
import com.cryptoexchange.gateway.security.GatewayJwtClaims;
import com.cryptoexchange.gateway.security.GatewayJwtValidator;
import com.cryptoexchange.gateway.security.exception.ExpiredTokenException;
import com.cryptoexchange.gateway.security.exception.InvalidTokenException;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.Ordered;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.server.PathContainer;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilter;
import org.springframework.web.server.WebFilterChain;
import org.springframework.web.util.pattern.PathPattern;
import org.springframework.web.util.pattern.PathPatternParser;
import reactor.core.publisher.Mono;

/**
 * Perimeter defense WebFilter validating RS256 JWT access tokens on protected endpoints, rejecting
 * unauthenticated requests with RFC 7807 problem details, and propagating verified user identity
 * headers (X-User-Id, X-User-Role) downstream.
 */
@Component
public class JwtGatekeeperFilter implements WebFilter, Ordered {

    private static final Logger log = LoggerFactory.getLogger(JwtGatekeeperFilter.class);
    private static final String BEARER_PREFIX = "Bearer ";
    private static final PathPatternParser PATH_PATTERN_PARSER = PathPatternParser.defaultInstance;

    private final GatewayJwtValidator jwtValidator;
    private final List<PathPattern> publicPathPatterns;
    private final boolean apiDocsEnabled;
    private final ErrorResponseRenderer errorResponseRenderer;

    public JwtGatekeeperFilter(
            GatewayJwtValidator jwtValidator,
            GatewaySecurityProperties securityProperties,
            GatewayApiDocsProperties apiDocsProperties,
            ErrorResponseRenderer errorResponseRenderer) {
        this.jwtValidator = jwtValidator;
        this.apiDocsEnabled = apiDocsProperties != null && apiDocsProperties.enabled();
        this.errorResponseRenderer = errorResponseRenderer;
        List<String> endpoints =
                securityProperties != null && securityProperties.publicEndpoints() != null
                        ? securityProperties.publicEndpoints()
                        : List.of();
        this.publicPathPatterns =
                endpoints.stream()
                        .filter(pattern -> pattern != null && !pattern.isBlank())
                        .map(String::trim)
                        .map(PATH_PATTERN_PARSER::parse)
                        .toList();
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain) {
        // 1. Immediately bypass CORS preflight OPTIONS requests
        if (HttpMethod.OPTIONS.equals(exchange.getRequest().getMethod())) {
            return chain.filter(exchange);
        }

        // 2. Canonicalize request path to defeat traversal and encoding bypasses
        String rawPath = exchange.getRequest().getPath().value();
        String canonicalPath = PathCanonicalizer.canonicalize(rawPath);
        PathContainer pathContainer = PathContainer.parsePath(canonicalPath);

        // 3. Bypass whitelisted public endpoints
        for (PathPattern pattern : publicPathPatterns) {
            if (pattern.matches(pathContainer)) {
                return chain.filter(exchange);
            }
        }

        // 3b. Bypass exact canonical GET API documentation endpoints only when API docs are enabled
        String uriRawPath = exchange.getRequest().getURI().getRawPath();
        if (apiDocsEnabled
                && ApiDocsPaths.isExactPublicGetRequest(
                        exchange.getRequest().getMethod(), uriRawPath, canonicalPath)) {
            return chain.filter(exchange);
        }

        // 4. Verify Authorization header format
        List<String> authHeaders =
                exchange.getRequest().getHeaders().get(HeaderConstants.AUTHORIZATION);
        if (authHeaders == null || authHeaders.size() != 1) {
            log.debug(
                    "Missing or multiple Authorization headers on protected path: {}",
                    canonicalPath);
            return failUnauthorized(
                    exchange, ErrorCode.UNAUTHORIZED, "Authentication token required");
        }

        String authHeader = authHeaders.get(0);
        if (authHeader == null
                || !authHeader.regionMatches(true, 0, BEARER_PREFIX, 0, BEARER_PREFIX.length())) {
            log.debug("Non-Bearer Authorization header on protected path: {}", canonicalPath);
            return failUnauthorized(
                    exchange, ErrorCode.UNAUTHORIZED, "Bearer authentication required");
        }

        String token = authHeader.substring(BEARER_PREFIX.length()).trim();
        if (token.isEmpty()) {
            return failUnauthorized(
                    exchange, ErrorCode.UNAUTHORIZED, "Authentication token required");
        }

        // 5. Cryptographically validate RS256 JWT access token
        GatewayJwtClaims claims;
        try {
            claims = jwtValidator.parseAndValidateAccessToken(token);
        } catch (ExpiredTokenException e) {
            log.debug("Access token expired on path {}: {}", canonicalPath, e.getMessage());
            return failUnauthorized(
                    exchange, ErrorCode.TOKEN_EXPIRED, "Authentication token has expired");
        } catch (InvalidTokenException e) {
            log.debug("Access token invalid on path {}: {}", canonicalPath, e.getMessage());
            return failUnauthorized(
                    exchange, ErrorCode.TOKEN_INVALID, "Authentication token is invalid");
        }

        // 6. Mutate request injecting verified identity headers downstream
        ServerHttpRequest mutatedRequest =
                exchange.getRequest()
                        .mutate()
                        .headers(
                                headers -> {
                                    headers.set(HeaderConstants.X_USER_ID, claims.userId());
                                    headers.set(HeaderConstants.X_USER_ROLE, claims.role());
                                })
                        .build();

        return chain.filter(exchange.mutate().request(mutatedRequest).build());
    }

    private Mono<Void> failUnauthorized(
            ServerWebExchange exchange, ErrorCode errorCode, String message) {
        return errorResponseRenderer.render(exchange, HttpStatus.UNAUTHORIZED, errorCode, message);
    }

    @Override
    public int getOrder() {
        return Ordered.HIGHEST_PRECEDENCE + 3;
    }
}
