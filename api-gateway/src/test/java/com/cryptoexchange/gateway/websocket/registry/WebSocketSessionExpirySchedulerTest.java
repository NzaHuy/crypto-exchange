package com.cryptoexchange.gateway.websocket.registry;

import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.cryptoexchange.gateway.websocket.config.GatewayWebSocketProperties;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class WebSocketSessionExpirySchedulerTest {

    @Test
    @DisplayName("Should periodically invoke expireStaleSessions and stop cleanly")
    void shouldPeriodicallySweepExpiredSessions() throws InterruptedException {
        WebSocketSubscriptionRegistry registry = mock(WebSocketSubscriptionRegistry.class);
        when(registry.expireStaleSessions()).thenReturn(1);

        GatewayWebSocketProperties properties = new GatewayWebSocketProperties(50, 512, 5, 100L);
        WebSocketSessionExpiryScheduler scheduler =
                new WebSocketSessionExpiryScheduler(registry, properties);

        scheduler.start();
        try {
            Thread.sleep(250);
            verify(registry, atLeastOnce()).expireStaleSessions();
        } finally {
            scheduler.stop();
        }
    }
}
