package com.cryptoexchange.gateway.filter;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;

class PathCanonicalizerTest {

    @ParameterizedTest
    @NullAndEmptySource
    @DisplayName("Should return slash for null or empty path")
    void shouldReturnSlashForNullOrEmpty(String path) {
        assertThat(PathCanonicalizer.canonicalize(path)).isEqualTo("/");
    }

    @Test
    @DisplayName("Should resolve single dot and double dot traversal segments")
    void shouldResolveDotSegments() {
        assertThat(PathCanonicalizer.canonicalize("/api/v1/market/../wallet/balances"))
                .isEqualTo("/api/v1/wallet/balances");
        assertThat(PathCanonicalizer.canonicalize("/api/./v1/./wallet/./balances"))
                .isEqualTo("/api/v1/wallet/balances");
        assertThat(PathCanonicalizer.canonicalize("/../../../../test")).isEqualTo("/test");
    }

    @Test
    @DisplayName("Should collapse consecutive multiple slashes and normalize backslashes")
    void shouldNormalizeSlashes() {
        assertThat(PathCanonicalizer.canonicalize("///api//v1///wallet//balances"))
                .isEqualTo("/api/v1/wallet/balances");
        assertThat(PathCanonicalizer.canonicalize("/api\\v1\\wallet\\balances"))
                .isEqualTo("/api/v1/wallet/balances");
    }

    @Test
    @DisplayName("Should strip matrix parameters from path segments")
    void shouldStripMatrixParameters() {
        assertThat(PathCanonicalizer.canonicalize("/api/v1/market;foo=bar/trades;jsessionid=123"))
                .isEqualTo("/api/v1/market/trades");
    }

    @Test
    @DisplayName("Should decode single and multi-pass URL encoded characters")
    void shouldDecodeMultiPassUrlEncoding() {
        assertThat(PathCanonicalizer.canonicalize("/api/v1/%6d%61%72%6b%65%74/trades"))
                .isEqualTo("/api/v1/market/trades");
        assertThat(PathCanonicalizer.canonicalize("/api/v1/market/%252e%252e/wallet/balances"))
                .isEqualTo("/api/v1/wallet/balances");
    }

    @Test
    @DisplayName("Should preserve trailing slash when present")
    void shouldPreserveTrailingSlash() {
        assertThat(PathCanonicalizer.canonicalize("/api/v1/auth/login/"))
                .isEqualTo("/api/v1/auth/login/");
    }

    @Test
    @DisplayName("Should handle malformed URL encoding gracefully")
    void shouldHandleMalformedUrlEncodingGracefully() {
        assertThat(PathCanonicalizer.canonicalize("/api/v1/%ZZ/test"))
                .isEqualTo("/api/v1/%ZZ/test");
    }
}
