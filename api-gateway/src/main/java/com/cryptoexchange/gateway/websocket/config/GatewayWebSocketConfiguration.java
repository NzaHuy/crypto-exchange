package com.cryptoexchange.gateway.websocket.config;

import com.cryptoexchange.gateway.websocket.handler.GatewayWebSocketHandler;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.reactive.HandlerMapping;
import org.springframework.web.reactive.handler.SimpleUrlHandlerMapping;
import org.springframework.web.reactive.socket.server.support.WebSocketHandlerAdapter;

/**
 * Spring WebFlux WebSocket configuration mapping /ws to GatewayWebSocketHandler with higher
 * precedence than Spring Cloud Gateway route predicates and declarative CORS enforcement.
 */
@Configuration
@EnableConfigurationProperties({GatewayWebSocketProperties.class, GatewayJwtProperties.class})
public class GatewayWebSocketConfiguration {

    private final GatewayWebSocketHandler handler;
    private final String allowedOrigins;

    public GatewayWebSocketConfiguration(
            GatewayWebSocketHandler handler,
            @Value("${CORS_ALLOWED_ORIGINS:http://localhost:3000}") String allowedOrigins) {
        this.handler = handler;
        this.allowedOrigins = allowedOrigins;
    }

    @Bean
    public HandlerMapping webSocketHandlerMapping() {
        SimpleUrlHandlerMapping mapping = new SimpleUrlHandlerMapping();
        mapping.setUrlMap(Map.of("/ws", handler));
        mapping.setOrder(-1);

        CorsConfiguration corsConfig = new CorsConfiguration();
        for (String origin : allowedOrigins.split(",")) {
            String trimmed = origin.trim();
            if (!trimmed.isBlank()) {
                corsConfig.addAllowedOrigin(trimmed);
            }
        }
        corsConfig.setAllowedMethods(List.of("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS"));
        corsConfig.setAllowedHeaders(List.of("Authorization", "Content-Type", "X-Trace-Id"));
        corsConfig.setExposedHeaders(
                List.of(
                        "X-RateLimit-Limit",
                        "X-RateLimit-Remaining",
                        "X-RateLimit-Reset",
                        "X-Trace-Id"));
        corsConfig.setAllowCredentials(true);
        corsConfig.setMaxAge(3600L);
        mapping.setCorsConfigurations(Map.of("/ws", corsConfig));

        return mapping;
    }

    @Bean
    public WebSocketHandlerAdapter webSocketHandlerAdapter() {
        return new WebSocketHandlerAdapter();
    }
}
