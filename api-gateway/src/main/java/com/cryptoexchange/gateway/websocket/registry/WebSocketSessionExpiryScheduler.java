package com.cryptoexchange.gateway.websocket.registry;

import com.cryptoexchange.gateway.websocket.config.GatewayWebSocketProperties;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import java.time.Duration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import reactor.core.Disposable;
import reactor.core.publisher.Flux;

/**
 * Periodically sweeps expired WebSocket session authentications so stale sessions are proactively
 * de-authenticated and notified with a {@code SESSION_EXPIRED} event.
 */
@Component
public class WebSocketSessionExpiryScheduler {

    private static final Logger log =
            LoggerFactory.getLogger(WebSocketSessionExpiryScheduler.class);

    private final WebSocketSubscriptionRegistry subscriptionRegistry;
    private final GatewayWebSocketProperties properties;
    private Disposable sweepSubscription;

    public WebSocketSessionExpiryScheduler(
            WebSocketSubscriptionRegistry subscriptionRegistry,
            GatewayWebSocketProperties properties) {
        this.subscriptionRegistry = subscriptionRegistry;
        this.properties = properties != null ? properties : GatewayWebSocketProperties.DEFAULT;
    }

    @PostConstruct
    public void start() {
        Duration interval = Duration.ofMillis(properties.sessionExpirySweepIntervalMs());
        this.sweepSubscription =
                Flux.interval(interval)
                        .subscribe(
                                tick -> {
                                    try {
                                        int expired = subscriptionRegistry.expireStaleSessions();
                                        if (expired > 0) {
                                            log.debug(
                                                    "Expired {} stale WebSocket authentication"
                                                            + " session(s)",
                                                    expired);
                                        }
                                    } catch (Exception e) {
                                        log.warn(
                                                "WebSocket session expiry sweep failed on tick: {}",
                                                e.getMessage());
                                    }
                                },
                                error ->
                                        log.warn(
                                                "WebSocket session expiry sweep encountered an"
                                                        + " error: {}",
                                                error.getMessage()));
    }

    @PreDestroy
    public void stop() {
        if (sweepSubscription != null && !sweepSubscription.isDisposed()) {
            sweepSubscription.dispose();
        }
    }
}
