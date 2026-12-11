package com.cryptoexchange.trading.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import com.cryptoexchange.common.constant.HeaderConstants;
import com.cryptoexchange.common.enums.ErrorCode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.FilterChain;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;

class InternalAuthenticationFilterTest {

    private Http401AuthenticationEntryPoint entryPoint;
    private InternalAuthenticationFilter filter;
    private FilterChain filterChain;

    @BeforeEach
    void setUp() {
        entryPoint = new Http401AuthenticationEntryPoint(new ObjectMapper(), null);
        filter = new InternalAuthenticationFilter(entryPoint);
        filterChain = mock(FilterChain.class);
        SecurityContextHolder.clearContext();
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("shouldNotFilter bypasses public /pairs and /actuator paths")
    void shouldBypassPublicPaths() {
        assertThat(filter.shouldNotFilter(new MockHttpServletRequest("GET", "/pairs"))).isTrue();
        assertThat(filter.shouldNotFilter(new MockHttpServletRequest("GET", "/pairs/"))).isTrue();
        assertThat(filter.shouldNotFilter(new MockHttpServletRequest("GET", "/pairs/BTC_USDT")))
                .isTrue();
        assertThat(
                        filter.shouldNotFilter(
                                new MockHttpServletRequest("GET", "/api/v1/trading/pairs")))
                .isTrue();
        assertThat(
                        filter.shouldNotFilter(
                                new MockHttpServletRequest(
                                        "GET", "/api/v1/trading/pairs/BTC_USDT")))
                .isTrue();
        assertThat(filter.shouldNotFilter(new MockHttpServletRequest("GET", "/actuator/health")))
                .isTrue();
        assertThat(filter.shouldNotFilter(new MockHttpServletRequest("POST", "/orders"))).isFalse();
        assertThat(
                        filter.shouldNotFilter(
                                new MockHttpServletRequest("POST", "/api/v1/trading/orders")))
                .isFalse();
    }

    @Test
    @DisplayName("Valid X-User-Id and role populates SecurityContext and invokes filterChain")
    void shouldAuthenticateValidUserAndNormalizeRole() throws Exception {
        UUID userId = UUID.randomUUID();
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/orders");
        request.addHeader(HeaderConstants.X_USER_ID, userId.toString());
        request.addHeader(HeaderConstants.X_USER_ROLE, "admin");
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response, filterChain);

        verify(filterChain).doFilter(request, response);
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        assertThat(auth).isNotNull();
        assertThat(auth.getPrincipal()).isEqualTo(userId);
        assertThat(auth.getAuthorities()).extracting("authority").containsExactly("ROLE_ADMIN");
    }

    @Test
    @DisplayName("Blank X-User-Id fails closed with 401 TOKEN_INVALID")
    void shouldFailClosedOnBlankUserId() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/orders");
        request.addHeader(HeaderConstants.X_USER_ID, "   ");
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response, filterChain);

        verify(filterChain, never()).doFilter(any(), any());
        assertThat(response.getStatus()).isEqualTo(401);
        assertThat(request.getAttribute(SecurityConstants.AUTH_ERROR_CODE))
                .isEqualTo(ErrorCode.TOKEN_INVALID);
    }

    @Test
    @DisplayName("Malformed X-User-Id fails closed with 401 TOKEN_INVALID")
    void shouldFailClosedOnMalformedUserId() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/orders");
        request.addHeader(HeaderConstants.X_USER_ID, "bad-uuid");
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response, filterChain);

        verify(filterChain, never()).doFilter(any(), any());
        assertThat(response.getStatus()).isEqualTo(401);
        assertThat(response.getContentAsString()).contains("TOKEN_INVALID");
    }

    @Test
    @DisplayName("Missing X-User-Id passes through unauthenticated to Spring Security")
    void shouldPassThroughWhenHeaderMissing() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/orders");
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response, filterChain);

        verify(filterChain).doFilter(request, response);
        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
    }
}
