package com.cryptoexchange.auth.security;

import com.cryptoexchange.auth.domain.UserRole;
import com.cryptoexchange.common.constant.HeaderConstants;
import com.cryptoexchange.common.enums.ErrorCode;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.authentication.WebAuthenticationDetailsSource;
import org.springframework.security.web.authentication.preauth.PreAuthenticatedAuthenticationToken;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Dual-mode internal authentication filter supporting gateway-forwarded identity headers
 * (X-User-Id) and direct RS256 Bearer JWT verification fallback per ADR 0016.
 */
public class InternalAuthenticationFilter extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger(InternalAuthenticationFilter.class);
    private static final String BEARER_PREFIX = "Bearer ";

    private final JwtTokenProvider jwtTokenProvider;
    private final Http401AuthenticationEntryPoint authenticationEntryPoint;

    public InternalAuthenticationFilter(
            JwtTokenProvider jwtTokenProvider,
            Http401AuthenticationEntryPoint authenticationEntryPoint) {
        this.jwtTokenProvider = jwtTokenProvider;
        this.authenticationEntryPoint = authenticationEntryPoint;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String path = request.getRequestURI();
        if (path == null) {
            return false;
        }
        String normalized =
                path.endsWith("/") && path.length() > 1
                        ? path.substring(0, path.length() - 1)
                        : path;
        return normalized.equals("/register")
                || normalized.equals("/login")
                || normalized.equals("/actuator")
                || normalized.startsWith("/actuator/");
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
            throws ServletException, IOException {

        // 1. Gateway Ingress Mode: Trusted X-User-Id header
        String xUserId = request.getHeader(HeaderConstants.X_USER_ID);
        if (xUserId != null) {
            if (xUserId.isBlank()) {
                log.warn(
                        "Fail-closed: Blank X-User-Id header received on {}",
                        request.getRequestURI());
                request.setAttribute(SecurityConstants.AUTH_ERROR_CODE, ErrorCode.TOKEN_INVALID);
                authenticationEntryPoint.commence(
                        request, response, new InvalidTokenException("Blank X-User-Id header"));
                return;
            }

            UUID userId;
            try {
                userId = UUID.fromString(xUserId.trim());
            } catch (IllegalArgumentException e) {
                log.warn(
                        "Fail-closed: Malformed X-User-Id header received on {}",
                        request.getRequestURI());
                request.setAttribute(SecurityConstants.AUTH_ERROR_CODE, ErrorCode.TOKEN_INVALID);
                authenticationEntryPoint.commence(
                        request,
                        response,
                        new InvalidTokenException("Malformed X-User-Id header", e));
                return;
            }

            UserRole role = resolveUserRole(request.getHeader(HeaderConstants.X_USER_ROLE));
            setSecurityContext(userId, role, request);
            filterChain.doFilter(request, response);
            return;
        }

        // 2. Direct Bearer Token Fallback Mode
        String authHeader = request.getHeader(HeaderConstants.AUTHORIZATION);
        if (authHeader != null
                && authHeader.regionMatches(true, 0, BEARER_PREFIX, 0, BEARER_PREFIX.length())) {
            String token = authHeader.substring(BEARER_PREFIX.length()).trim();
            try {
                JwtClaims claims = jwtTokenProvider.parseAndValidateAccessToken(token);
                setSecurityContext(claims.userId(), claims.role(), request);
            } catch (ExpiredTokenException e) {
                log.debug("Expired access token on request {}", request.getRequestURI(), e);
                request.setAttribute(SecurityConstants.AUTH_ERROR_CODE, ErrorCode.TOKEN_EXPIRED);
                authenticationEntryPoint.commence(request, response, e);
                return;
            } catch (InvalidTokenException e) {
                log.debug("Invalid access token on request {}", request.getRequestURI(), e);
                request.setAttribute(SecurityConstants.AUTH_ERROR_CODE, ErrorCode.TOKEN_INVALID);
                authenticationEntryPoint.commence(request, response, e);
                return;
            }
        }

        // 3. Unauthenticated / Passthrough to Spring Security Authorization
        filterChain.doFilter(request, response);
    }

    private static UserRole resolveUserRole(String roleHeader) {
        if (roleHeader != null && !roleHeader.isBlank()) {
            String normalized = roleHeader.trim().toUpperCase(Locale.ROOT);
            if (!normalized.startsWith("ROLE_")) {
                normalized = "ROLE_" + normalized;
            }
            try {
                return UserRole.valueOf(normalized);
            } catch (IllegalArgumentException e) {
                log.debug("Unrecognized X-User-Role, falling back to ROLE_USER");
            }
        }
        return UserRole.ROLE_USER;
    }

    private static void setSecurityContext(UUID userId, UserRole role, HttpServletRequest request) {
        List<SimpleGrantedAuthority> authorities = List.of(new SimpleGrantedAuthority(role.name()));
        PreAuthenticatedAuthenticationToken authentication =
                new PreAuthenticatedAuthenticationToken(userId, null, authorities);
        authentication.setDetails(new WebAuthenticationDetailsSource().buildDetails(request));
        SecurityContextHolder.getContext().setAuthentication(authentication);
    }
}
