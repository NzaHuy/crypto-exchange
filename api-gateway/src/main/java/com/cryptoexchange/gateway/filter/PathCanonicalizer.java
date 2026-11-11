package com.cryptoexchange.gateway.filter;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Defensive path normalizer neutralizing directory traversal (dot-segments), matrix parameters,
 * duplicate slashes, and multi-pass URL encoding bypass attacks.
 */
final class PathCanonicalizer {

    private static final Pattern MATRIX_PARAM_PATTERN = Pattern.compile(";[^/]*");
    private static final Pattern MULTIPLE_SLASHES_PATTERN = Pattern.compile("/+");
    private static final int MAX_DECODE_PASSES = 3;

    private PathCanonicalizer() {
        // Utility class
    }

    /**
     * Canonicalizes raw or encoded URI paths by decoding recursively, stripping matrix parameters,
     * normalizing separators, and resolving relative segments (/../ and /./).
     *
     * @param path raw incoming path
     * @return normalized canonical path starting with /
     */
    static String canonicalize(String path) {
        if (path == null || path.isEmpty()) {
            return "/";
        }

        String decoded = decodeRecursively(path);
        String sanitized = decoded.replace('\\', '/');
        sanitized = MATRIX_PARAM_PATTERN.matcher(sanitized).replaceAll("");
        sanitized = MULTIPLE_SLASHES_PATTERN.matcher(sanitized).replaceAll("/");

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

    private static String decodeRecursively(String path) {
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
}
