package com.cryptoexchange.gateway.websocket.config;

import com.cryptoexchange.gateway.websocket.handler.GatewayWebSocketHandler;
import java.util.Map;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.reactive.HandlerMapping;
import org.springframework.web.reactive.handler.SimpleUrlHandlerMapping;
import org.springframework.web.reactive.socket.server.support.WebSocketHandlerAdapter;

/**
 * Spring WebFlux WebSocket configuration mapping /ws to GatewayWebSocketHandler with higher
 * precedence than Spring Cloud Gateway route predicates. Global CORS is handled natively via
 * application.yml per ADR 0014.
 */
@Configuration
@EnableConfigurationProperties({GatewayWebSocketProperties.class, GatewayJwtProperties.class})
public class GatewayWebSocketConfiguration {

    private final GatewayWebSocketHandler handler;

    public GatewayWebSocketConfiguration(GatewayWebSocketHandler handler) {
        this.handler = handler;
    }

    @Bean
    public HandlerMapping webSocketHandlerMapping() {
        SimpleUrlHandlerMapping mapping = new SimpleUrlHandlerMapping();
        mapping.setUrlMap(Map.of("/ws", handler));
        mapping.setOrder(-1);
        return mapping;
    }

    @Bean
    public WebSocketHandlerAdapter webSocketHandlerAdapter() {
        return new WebSocketHandlerAdapter();
    }
}
