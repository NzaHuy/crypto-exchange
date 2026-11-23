package com.cryptoexchange.gateway.ratelimit;

import java.net.InetSocketAddress;
import java.util.List;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.cloud.gateway.filter.ratelimit.KeyResolver;
import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

/**
 * Resolves the client IP address from ServerWebExchange securely. Defends against X-Forwarded-For
 * header spoofing by only honoring proxy headers if the immediate connection comes from a
 * configured trusted proxy, and traverses proxy chains right-to-left. Also strips ephemeral ports
 * to prevent rate limit bypass.
 */
@Component("clientIpResolver")
@Primary
public class ClientIpResolver implements KeyResolver {

    private static final Logger log = LoggerFactory.getLogger(ClientIpResolver.class);
    private static final String X_FORWARDED_FOR = "X-Forwarded-For";
    private static final String UNKNOWN_IP = "unknown";

    private final Set<String> trustedProxies;

    public ClientIpResolver(GatewayRateLimitProperties properties) {
        List<String> proxies = (properties != null) ? properties.trustedProxies() : List.of();
        this.trustedProxies = (proxies != null) ? Set.copyOf(proxies) : Set.of();
    }

    @Override
    public Mono<String> resolve(ServerWebExchange exchange) {
        return Mono.just(resolveClientIp(exchange));
    }

    /**
     * Resolves client IP address from ServerWebExchange.
     *
     * @param exchange the reactive server web exchange
     * @return resolved client IP string, or "unknown" if cannot be determined
     */
    public String resolveClientIp(ServerWebExchange exchange) {
        InetSocketAddress remoteAddress = exchange.getRequest().getRemoteAddress();
        if (remoteAddress == null) {
            log.warn(
                    "Unable to resolve remote socket address for exchange id={}",
                    exchange.getRequest().getId());
            return UNKNOWN_IP;
        }

        String rawHost =
                (remoteAddress.getAddress() != null)
                        ? remoteAddress.getAddress().getHostAddress()
                        : remoteAddress.getHostString();
        String remoteIp = cleanIp(rawHost);
        if (remoteIp == null) {
            log.warn(
                    "Cleaned remote IP is empty for rawHost='{}' exchange id={}",
                    rawHost,
                    exchange.getRequest().getId());
            return UNKNOWN_IP;
        }

        // If the immediate connection does not come from a trusted proxy,
        // ignore X-Forwarded-For completely to prevent spoofing.
        if (!trustedProxies.contains(remoteIp)) {
            return remoteIp;
        }

        // If from a trusted proxy, extract client IP from X-Forwarded-For walking from right to
        // left
        // across all header values (to defend against multiple header entries)
        List<String> forwardedHeaders = exchange.getRequest().getHeaders().get(X_FORWARDED_FOR);
        if (forwardedHeaders != null && !forwardedHeaders.isEmpty()) {
            for (int h = forwardedHeaders.size() - 1; h >= 0; h--) {
                String forwardedLine = forwardedHeaders.get(h);
                if (forwardedLine != null && !forwardedLine.isBlank()) {
                    String[] ips = forwardedLine.split(",");
                    for (int i = ips.length - 1; i >= 0; i--) {
                        String candidateIp = cleanIp(ips[i]);
                        if (candidateIp != null && !trustedProxies.contains(candidateIp)) {
                            return candidateIp;
                        }
                    }
                }
            }
        }

        return remoteIp;
    }

    /**
     * Normalizes IP strings by trimming whitespace and removing optional port or IPv6 brackets.
     *
     * @param rawIp the raw IP string (e.g. "192.168.1.1:8080", "[2001:db8::1]:443")
     * @return clean IP address, or null if blank
     */
    static String cleanIp(String rawIp) {
        if (rawIp == null) {
            return null;
        }
        String trimmed = rawIp.trim();
        if (trimmed.isEmpty()) {
            return null;
        }

        // Handle bracketed IPv6: "[2001:db8::1]:port" or "[2001:db8::1]"
        if (trimmed.startsWith("[")) {
            int closingBracket = trimmed.indexOf(']');
            if (closingBracket != -1) {
                trimmed = trimmed.substring(1, closingBracket);
            }
        } else {
            // Handle IPv4 with port: single colon "192.168.1.1:8080"
            int firstColon = trimmed.indexOf(':');
            if (firstColon != -1 && trimmed.indexOf(':', firstColon + 1) == -1) {
                trimmed = trimmed.substring(0, firstColon);
            }
        }

        // Normalize IPv4-mapped IPv6 address (e.g. ::ffff:127.0.0.1 -> 127.0.0.1)
        if (trimmed.regionMatches(true, 0, "::ffff:", 0, 7)) {
            trimmed = trimmed.substring(7);
        }

        return trimmed;
    }
}
