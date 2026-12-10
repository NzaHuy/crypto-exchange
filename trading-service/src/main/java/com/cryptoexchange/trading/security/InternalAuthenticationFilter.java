package com.cryptoexchange.trading.security;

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
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.authentication.WebAuthenticationDetailsSource;
import org.springframework.security.web.authentication.preauth.PreAuthenticatedAuthenticationToken;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Perimeter identity propagation filter that extracts and validates the gateway-forwarded X-User-Id
 * header, authenticating the user within Spring Security.
 */
public class InternalAuthenticationFilter extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger(InternalAuthenticationFilter.class);

    private final Http401AuthenticationEntryPoint authenticationEntryPoint;

    public InternalAuthenticationFilter(Http401AuthenticationEntryPoint authenticationEntryPoint) {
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
        return SecurityConstants.PUBLIC_EXACT_PATHS.contains(normalized)
                || normalized.startsWith("/pairs/")
                || normalized.startsWith("/api/v1/trading/pairs/")
                || normalized.startsWith("/actuator/");
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
            throws ServletException, IOException {

        String xUserId = request.getHeader(HeaderConstants.X_USER_ID);
        if (xUserId != null) {
            if (xUserId.isBlank()) {
                log.warn(
                        "Fail-closed: Blank X-User-Id header received on {}",
                        request.getRequestURI());
                request.setAttribute(SecurityConstants.AUTH_ERROR_CODE, ErrorCode.TOKEN_INVALID);
                authenticationEntryPoint.commence(
                        request, response, new BadCredentialsException("Blank X-User-Id header"));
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
                        new BadCredentialsException("Malformed X-User-Id header", e));
                return;
            }

            String role = resolveUserRole(request.getHeader(HeaderConstants.X_USER_ROLE));
            setSecurityContext(userId, role, request);
            filterChain.doFilter(request, response);
            return;
        }

        // Unauthenticated passthrough to Spring Security authorization check
        filterChain.doFilter(request, response);
    }

    private static String resolveUserRole(String roleHeader) {
        if (roleHeader != null && !roleHeader.isBlank()) {
            String normalized = roleHeader.trim().toUpperCase(Locale.ROOT);
            if (!normalized.startsWith("ROLE_")) {
                normalized = "ROLE_" + normalized;
            }
            return normalized;
        }
        return "ROLE_USER";
    }

    private static void setSecurityContext(UUID userId, String role, HttpServletRequest request) {
        List<SimpleGrantedAuthority> authorities = List.of(new SimpleGrantedAuthority(role));
        PreAuthenticatedAuthenticationToken authentication =
                new PreAuthenticatedAuthenticationToken(userId, null, authorities);
        authentication.setDetails(new WebAuthenticationDetailsSource().buildDetails(request));
        SecurityContextHolder.getContext().setAuthentication(authentication);
    }
}
