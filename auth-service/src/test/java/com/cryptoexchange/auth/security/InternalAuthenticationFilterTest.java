package com.cryptoexchange.auth.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.cryptoexchange.auth.domain.UserRole;
import com.cryptoexchange.common.constant.HeaderConstants;
import com.cryptoexchange.common.enums.ErrorCode;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import java.io.IOException;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;

class InternalAuthenticationFilterTest {

    private JwtTokenProvider jwtTokenProvider;
    private Http401AuthenticationEntryPoint authenticationEntryPoint;
    private InternalAuthenticationFilter filter;
    private FilterChain filterChain;

    @BeforeEach
    void setUp() {
        SecurityContextHolder.clearContext();
        jwtTokenProvider = mock(JwtTokenProvider.class);
        authenticationEntryPoint = mock(Http401AuthenticationEntryPoint.class);
        filter = new InternalAuthenticationFilter(jwtTokenProvider, authenticationEntryPoint);
        filterChain = mock(FilterChain.class);
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("Should authenticate when valid X-User-Id and X-User-Role headers are present")
    void shouldAuthenticateWhenValidXUserIdAndRolePresent() throws ServletException, IOException {
        UUID userId = UUID.randomUUID();
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/auth/me");
        request.addHeader(HeaderConstants.X_USER_ID, userId.toString());
        request.addHeader(HeaderConstants.X_USER_ROLE, "ROLE_ADMIN");
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response, filterChain);

        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        assertThat(auth).isNotNull();
        assertThat(auth.isAuthenticated()).isTrue();
        assertThat(auth.getPrincipal()).isEqualTo(userId);
        assertThat(auth.getAuthorities())
                .extracting("authority")
                .containsExactly(UserRole.ROLE_ADMIN.name());

        verify(filterChain).doFilter(request, response);
        verify(jwtTokenProvider, never()).parseAndValidateAccessToken(any());
        verify(authenticationEntryPoint, never()).commence(any(), any(), any());
    }

    @Test
    @DisplayName(
            "Should authenticate with default ROLE_USER when X-User-Role is omitted or unrecognized")
    void shouldAuthenticateWithDefaultRoleUserWhenXUserRoleOmitted()
            throws ServletException, IOException {
        UUID userId = UUID.randomUUID();
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/auth/me");
        request.addHeader(HeaderConstants.X_USER_ID, userId.toString());
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response, filterChain);

        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        assertThat(auth).isNotNull();
        assertThat(auth.getPrincipal()).isEqualTo(userId);
        assertThat(auth.getAuthorities())
                .extracting("authority")
                .containsExactly(UserRole.ROLE_USER.name());

        verify(filterChain).doFilter(request, response);
    }

    @Test
    @DisplayName("Should fail-closed with 401 when X-User-Id is malformed")
    void shouldFailClosedWhenXUserIdIsMalformed() throws ServletException, IOException {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/auth/me");
        request.addHeader(HeaderConstants.X_USER_ID, "malformed-not-a-uuid");
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response, filterChain);

        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
        assertThat(request.getAttribute(SecurityConstants.AUTH_ERROR_CODE))
                .isEqualTo(ErrorCode.TOKEN_INVALID);

        verify(authenticationEntryPoint)
                .commence(eq(request), eq(response), any(InvalidTokenException.class));
        verify(filterChain, never()).doFilter(request, response);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "   "})
    @DisplayName("Should fail-closed with 401 when X-User-Id is empty or whitespace")
    void shouldFailClosedWhenXUserIdIsBlank(String blankUserId)
            throws ServletException, IOException {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/auth/me");
        request.addHeader(HeaderConstants.X_USER_ID, blankUserId);
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response, filterChain);

        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
        assertThat(request.getAttribute(SecurityConstants.AUTH_ERROR_CODE))
                .isEqualTo(ErrorCode.TOKEN_INVALID);

        verify(authenticationEntryPoint)
                .commence(eq(request), eq(response), any(InvalidTokenException.class));
        verify(filterChain, never()).doFilter(request, response);
    }

    @Test
    @DisplayName("Should normalize unprefixed or lowercase X-User-Role headers")
    void shouldNormalizeUnprefixedOrLowercaseXUserRole() throws ServletException, IOException {
        UUID userId = UUID.randomUUID();
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/auth/me");
        request.addHeader(HeaderConstants.X_USER_ID, userId.toString());
        request.addHeader(HeaderConstants.X_USER_ROLE, "ADMIN");
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response, filterChain);

        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        assertThat(auth).isNotNull();
        assertThat(auth.getAuthorities())
                .extracting("authority")
                .containsExactly(UserRole.ROLE_ADMIN.name());
    }

    @Test
    @DisplayName("Should fallback to Bearer token when X-User-Id is absent")
    void shouldFallbackToBearerTokenWhenXUserIdAbsent() throws ServletException, IOException {
        UUID userId = UUID.randomUUID();
        JwtClaims claims =
                new JwtClaims(
                        userId, UserRole.ROLE_USER, "jti-12345", Instant.now().plusSeconds(900));
        when(jwtTokenProvider.parseAndValidateAccessToken("valid-access-token")).thenReturn(claims);

        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/auth/me");
        request.addHeader(HeaderConstants.AUTHORIZATION, "Bearer valid-access-token");
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response, filterChain);

        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        assertThat(auth).isNotNull();
        assertThat(auth.getPrincipal()).isEqualTo(userId);
        assertThat(auth.getAuthorities())
                .extracting("authority")
                .containsExactly(UserRole.ROLE_USER.name());

        verify(jwtTokenProvider).parseAndValidateAccessToken("valid-access-token");
        verify(filterChain).doFilter(request, response);
        verify(authenticationEntryPoint, never()).commence(any(), any(), any());
    }

    @Test
    @DisplayName("Should prioritize X-User-Id when both X-User-Id and Bearer token are present")
    void shouldPrioritizeXUserIdWhenBothHeadersPresent() throws ServletException, IOException {
        UUID gatewayUserId = UUID.randomUUID();

        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/auth/me");
        request.addHeader(HeaderConstants.X_USER_ID, gatewayUserId.toString());
        request.addHeader(HeaderConstants.AUTHORIZATION, "Bearer some-bearer-token");
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response, filterChain);

        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        assertThat(auth).isNotNull();
        assertThat(auth.getPrincipal()).isEqualTo(gatewayUserId);

        verify(jwtTokenProvider, never()).parseAndValidateAccessToken(any());
        verify(filterChain).doFilter(request, response);
    }

    @Test
    @DisplayName("Should reject with TOKEN_EXPIRED when Bearer token has expired")
    void shouldRejectWithTokenExpiredWhenBearerTokenExpired() throws ServletException, IOException {
        when(jwtTokenProvider.parseAndValidateAccessToken("expired-token"))
                .thenThrow(new ExpiredTokenException("Access token has expired"));

        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/auth/me");
        request.addHeader(HeaderConstants.AUTHORIZATION, "Bearer expired-token");
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response, filterChain);

        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
        assertThat(request.getAttribute(SecurityConstants.AUTH_ERROR_CODE))
                .isEqualTo(ErrorCode.TOKEN_EXPIRED);

        verify(authenticationEntryPoint)
                .commence(eq(request), eq(response), any(ExpiredTokenException.class));
        verify(filterChain, never()).doFilter(request, response);
    }

    @Test
    @DisplayName("Should reject with TOKEN_INVALID when Bearer token is forged or malformed")
    void shouldRejectWithTokenInvalidWhenBearerTokenForged() throws ServletException, IOException {
        when(jwtTokenProvider.parseAndValidateAccessToken("forged-token"))
                .thenThrow(new InvalidTokenException("Invalid JWT signature or structure"));

        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/auth/me");
        request.addHeader(HeaderConstants.AUTHORIZATION, "Bearer forged-token");
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response, filterChain);

        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
        assertThat(request.getAttribute(SecurityConstants.AUTH_ERROR_CODE))
                .isEqualTo(ErrorCode.TOKEN_INVALID);

        verify(authenticationEntryPoint)
                .commence(eq(request), eq(response), any(InvalidTokenException.class));
        verify(filterChain, never()).doFilter(request, response);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "/register",
                "/register/",
                "/login",
                "/login/",
                "/actuator",
                "/actuator/",
                "/actuator/health",
                "/actuator/prometheus"
            })
    @DisplayName("Should bypass filter execution for public endpoints via shouldNotFilter")
    void shouldBypassFilterForPublicEndpoints(String publicPath) throws ServletException {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", publicPath);
        assertThat(filter.shouldNotFilter(request)).isTrue();
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "/me",
                "/api/v1/auth/me",
                "/api/v1/auth/register",
                "/api/v1/auth/login",
                "/actuator-admin",
                "/actuators"
            })
    @DisplayName("Should not bypass filter execution for non-public endpoints via shouldNotFilter")
    void shouldNotBypassFilterForProtectedEndpoints(String protectedPath) {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", protectedPath);
        assertThat(filter.shouldNotFilter(request)).isFalse();
    }

    @Test
    @DisplayName("Should proceed with empty SecurityContext when no credentials are provided")
    void shouldProceedWithEmptyContextWhenNoCredentialsPresent()
            throws ServletException, IOException {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/auth/me");
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response, filterChain);

        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
        verify(filterChain).doFilter(request, response);
        verify(authenticationEntryPoint, never()).commence(any(), any(), any());
    }

    @Test
    @DisplayName("Should ignore non-Bearer Authorization header and proceed without authentication")
    void shouldIgnoreNonBearerAuthorizationHeader() throws ServletException, IOException {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/auth/me");
        request.addHeader(HeaderConstants.AUTHORIZATION, "Basic dXNlcjpwYXNz");
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response, filterChain);

        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
        verify(jwtTokenProvider, never()).parseAndValidateAccessToken(any());
        verify(filterChain).doFilter(request, response);
    }
}
