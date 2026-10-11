package com.cryptoexchange.gateway.filter;

import com.cryptoexchange.common.enums.ErrorCode;
import com.cryptoexchange.gateway.error.ErrorResponseRenderer;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.Ordered;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilter;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Mono;

/**
 * Defense-in-depth WebFilter blocking any requests targeting internal endpoints at the API Gateway
 * before route matching or handler mapping occurs.
 */
@Component
public class InternalEndpointBlockFilter implements WebFilter, Ordered {

    private static final Logger log = LoggerFactory.getLogger(InternalEndpointBlockFilter.class);

    private static final String INTERNAL_KEYWORD = "internal";
    private static final String INTERNAL_PATH_PREFIX = "/internal";
    private static final String INTERNAL_PATH_SEGMENT = "/internal/";
    private static final Pattern MATRIX_PARAM_PATTERN = Pattern.compile(";[^/]*");
    private static final Pattern MULTIPLE_SLASHES_PATTERN = Pattern.compile("/+");
    private static final int MAX_DECODE_PASSES = 3;

    private final ErrorResponseRenderer errorResponseRenderer;

    public InternalEndpointBlockFilter(ErrorResponseRenderer errorResponseRenderer) {
        this.errorResponseRenderer = errorResponseRenderer;
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain) {
        URI uri = exchange.getRequest().getURI();
        String normalizedPath = exchange.getRequest().getPath().value();
        String rawPath = uri.getRawPath();
        String uriPath = uri.getPath();
        String host = uri.getHost();
        String authority = uri.getAuthority();
        boolean isInternalAuthority =
                (host != null && INTERNAL_KEYWORD.equalsIgnoreCase(host))
                        || (authority != null
                                && (INTERNAL_KEYWORD.equalsIgnoreCase(authority)
                                        || authority
                                                .toLowerCase(Locale.ROOT)
                                                .startsWith("internal:")));

        boolean isBlocked =
                isInternalAuthority
                        || isInternalPath(normalizedPath)
                        || (rawPath != null
                                && !rawPath.equals(normalizedPath)
                                && isInternalPath(rawPath))
                        || (uriPath != null
                                && !uriPath.equals(normalizedPath)
                                && !uriPath.equals(rawPath)
                                && isInternalPath(uriPath));

        if (isBlocked) {
            log.warn(
                    "Blocked request to internal endpoint. Path: {}, RawPath: {}, Authority: {},"
                            + " Client: {}",
                    normalizedPath,
                    rawPath,
                    authority,
                    exchange.getRequest().getRemoteAddress());
            return blockInternalAccess(exchange);
        }

        return chain.filter(exchange);
    }

    boolean isInternalPath(String path) {
        if (path == null) {
            return false;
        }

        // Poison null byte check
        if (path.indexOf('\0') >= 0 || path.contains("%00")) {
            return true;
        }

        // Check raw canonical form first
        String rawCanonical = canonicalizePath(path);
        if (matchesInternalPatterns(rawCanonical)) {
            return true;
        }

        // Multi-pass recursive URL decoding to defeat nested/double encoding
        String decoded = decodeRecursively(path);
        String canonicalDecoded = canonicalizePath(decoded);
        return matchesInternalPatterns(canonicalDecoded);
    }

    private boolean matchesInternalPatterns(String path) {
        if (path == null || path.isEmpty()) {
            return false;
        }

        return path.equals(INTERNAL_PATH_PREFIX)
                || path.contains(INTERNAL_PATH_SEGMENT)
                || path.endsWith(INTERNAL_PATH_PREFIX);
    }

    private String canonicalizePath(String path) {
        if (path == null) {
            return "";
        }
        // Normalize backslashes to forward slashes, lower case, strip matrix params
        String sanitized = path.replace('\\', '/').toLowerCase(Locale.ROOT);
        sanitized = MATRIX_PARAM_PATTERN.matcher(sanitized).replaceAll("");
        sanitized = MULTIPLE_SLASHES_PATTERN.matcher(sanitized).replaceAll("/");

        // Resolve dot segments (/./ and /../)
        String[] rawSegments = sanitized.split("/");
        List<String> resolvedSegments = new ArrayList<>();
        for (String seg : rawSegments) {
            if (seg.isEmpty() || seg.equals(".")) {
                continue;
            }
            if (seg.equals("..")) {
                if (!resolvedSegments.isEmpty()) {
                    resolvedSegments.remove(resolvedSegments.size() - 1);
                }
            } else {
                resolvedSegments.add(seg);
            }
        }

        String canonical = "/" + String.join("/", resolvedSegments);
        if (sanitized.endsWith("/") && !canonical.endsWith("/")) {
            canonical += "/";
        }
        return canonical;
    }

    private String decodeRecursively(String path) {
        String current = path;
        for (int i = 0; i < MAX_DECODE_PASSES; i++) {
            try {
                String next = URLDecoder.decode(current, StandardCharsets.UTF_8);
                if (next.equals(current)) {
                    break;
                }
                current = next;
            } catch (IllegalArgumentException e) {
                break;
            }
        }
        return current;
    }

    private Mono<Void> blockInternalAccess(ServerWebExchange exchange) {
        return errorResponseRenderer.render(
                exchange,
                HttpStatus.FORBIDDEN,
                ErrorCode.FORBIDDEN,
                "Access to internal endpoints is blocked at API Gateway");
    }

    @Override
    public int getOrder() {
        return Ordered.HIGHEST_PRECEDENCE + 2;
    }
}
