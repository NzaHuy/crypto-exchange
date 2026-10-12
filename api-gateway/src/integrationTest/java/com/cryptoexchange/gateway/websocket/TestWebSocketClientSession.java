package com.cryptoexchange.gateway.websocket;

import java.net.URI;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import org.springframework.web.reactive.socket.WebSocketMessage;
import org.springframework.web.reactive.socket.client.ReactorNettyWebSocketClient;
import reactor.core.Disposable;
import reactor.core.publisher.Mono;
import reactor.core.publisher.Sinks;

/**
 * Shared test fixture managing a client WebSocket session, incoming message queue, and outgoing
 * sink for reactive integration testing.
 */
public final class TestWebSocketClientSession implements AutoCloseable {

    private final BlockingQueue<String> incomingMessages = new LinkedBlockingQueue<>();
    private final Sinks.Many<String> outgoingSink = Sinks.many().unicast().onBackpressureBuffer();
    private final Disposable subscription;

    public TestWebSocketClientSession(ReactorNettyWebSocketClient client, URI uri) {
        this.subscription =
                client.execute(
                                uri,
                                session -> {
                                    Mono<Void> send =
                                            session.send(
                                                    outgoingSink
                                                            .asFlux()
                                                            .map(session::textMessage));
                                    Mono<Void> receive =
                                            session.receive()
                                                    .map(WebSocketMessage::getPayloadAsText)
                                                    .doOnNext(incomingMessages::offer)
                                                    .then();
                                    return Mono.when(send, receive);
                                })
                        .subscribe();
    }

    public void send(String message) {
        outgoingSink.tryEmitNext(message);
    }

    public String receive(long timeoutSeconds) throws InterruptedException {
        return incomingMessages.poll(timeoutSeconds, TimeUnit.SECONDS);
    }

    @Override
    public void close() {
        outgoingSink.tryEmitComplete();
        subscription.dispose();
    }
}
