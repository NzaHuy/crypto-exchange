package com.cryptoexchange.wallet.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import com.cryptoexchange.common.constant.HeaderConstants;
import com.cryptoexchange.common.enums.ErrorCode;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import java.io.IOException;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;

@ExtendWith(MockitoExtension.class)
class InternalAuthenticationFilterTest {

    @Mock private Http401AuthenticationEntryPoint authenticationEntryPoint;
    @Mock private FilterChain filterChain;

    private InternalAuthenticationFilter filter;

    @BeforeEach
    void setUp() {
        filter = new InternalAuthenticationFilter(authenticationEntryPoint);
        SecurityContextHolder.clearContext();
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName(
            "Should authenticate user and propagate ROLE_USER when valid X-User-Id is provided")
    void doFilterInternal_validXUserId_setsSecurityContext() throws ServletException, IOException {
        UUID userId = UUID.randomUUID();
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/deposit");
        request.addHeader(HeaderConstants.X_USER_ID, userId.toString());
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response, filterChain);

        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        assertThat(auth).isNotNull();
        assertThat(auth.getPrincipal()).isEqualTo(userId);
        assertThat(auth.getAuthorities()).extracting("authority").containsExactly("ROLE_USER");
        verify(filterChain).doFilter(request, response);
        verify(authenticationEntryPoint, never()).commence(any(), any(), any());
    }

    @Test
    @DisplayName("Should normalize and map custom role from X-User-Role header")
    void doFilterInternal_customRole_mapsRoleCorrectly() throws ServletException, IOException {
        UUID userId = UUID.randomUUID();
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/deposit");
        request.addHeader(HeaderConstants.X_USER_ID, userId.toString());
        request.addHeader(HeaderConstants.X_USER_ROLE, "ADMIN");
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response, filterChain);

        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        assertThat(auth).isNotNull();
        assertThat(auth.getAuthorities()).extracting("authority").containsExactly("ROLE_ADMIN");
        verify(filterChain).doFilter(request, response);
    }

    @Test
    @DisplayName("Should fail-closed with TOKEN_INVALID when X-User-Id is blank")
    void doFilterInternal_blankXUserId_callsEntryPoint() throws ServletException, IOException {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/deposit");
        request.addHeader(HeaderConstants.X_USER_ID, "   ");
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response, filterChain);

        assertThat(request.getAttribute(SecurityConstants.AUTH_ERROR_CODE))
                .isEqualTo(ErrorCode.TOKEN_INVALID);
        verify(authenticationEntryPoint).commence(eq(request), eq(response), any());
        verify(filterChain, never()).doFilter(any(), any());
        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
    }

    @Test
    @DisplayName("Should fail-closed with TOKEN_INVALID when X-User-Id is malformed UUID")
    void doFilterInternal_malformedXUserId_callsEntryPoint() throws ServletException, IOException {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/deposit");
        request.addHeader(HeaderConstants.X_USER_ID, "not-a-valid-uuid");
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response, filterChain);

        assertThat(request.getAttribute(SecurityConstants.AUTH_ERROR_CODE))
                .isEqualTo(ErrorCode.TOKEN_INVALID);
        verify(authenticationEntryPoint).commence(eq(request), eq(response), any());
        verify(filterChain, never()).doFilter(any(), any());
        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
    }

    @Test
    @DisplayName("Should passthrough when X-User-Id header is absent")
    void doFilterInternal_missingXUserId_passthrough() throws ServletException, IOException {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/deposit");
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response, filterChain);

        verify(filterChain).doFilter(request, response);
        verify(authenticationEntryPoint, never()).commence(any(), any(), any());
        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
    }

    @Test
    @DisplayName("Should skip filter for public actuator health path")
    void shouldNotFilter_actuatorPath_returnsTrue() {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/actuator/health");
        assertThat(filter.shouldNotFilter(request)).isTrue();
    }

    @Test
    @DisplayName("Should not skip filter for protected business paths")
    void shouldNotFilter_businessPath_returnsFalse() {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/deposit");
        assertThat(filter.shouldNotFilter(request)).isFalse();
    }

    @Test
    @DisplayName("Should skip filter for internal service-to-service paths")
    void shouldNotFilter_internalPath_returnsTrue() {
        MockHttpServletRequest request =
                new MockHttpServletRequest("POST", "/internal/v1/wallets/reserve");
        assertThat(filter.shouldNotFilter(request)).isTrue();
    }
}
