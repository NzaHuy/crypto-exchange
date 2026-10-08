package com.cryptoexchange.gateway.websocket.config;

import com.cryptoexchange.gateway.websocket.handler.GatewayWebSocketHandler;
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

    @Bean
    public HandlerMapping webSocketHandlerMapping(
            GatewayWebSocketHandler handler,
            @Value("${CORS_ALLOWED_ORIGINS:http://localhost:3000}") String allowedOrigins) {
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
        corsConfig.addAllowedMethod("*");
        corsConfig.addAllowedHeader("*");
        corsConfig.setAllowCredentials(true);
        mapping.setCorsConfigurations(Map.of("/ws", corsConfig));

        return mapping;
    }

    @Bean
    public WebSocketHandlerAdapter webSocketHandlerAdapter() {
        return new WebSocketHandlerAdapter();
    }
}
