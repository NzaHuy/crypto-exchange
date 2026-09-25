package com.cryptoexchange.marketdata.client.binance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.cryptoexchange.marketdata.client.binance.config.BinanceProperties;
import com.cryptoexchange.marketdata.client.binance.parser.BinanceStreamParser;
import com.cryptoexchange.marketdata.client.binance.reconnect.BackoffStrategy;
import com.cryptoexchange.marketdata.port.MarketDataStreamListener;
import java.lang.reflect.Field;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.nio.ByteBuffer;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class BinanceWebSocketClientTest {

    private BinanceProperties properties;
    private BinanceStreamParser parser;
    private MarketDataStreamListener listener;
    private HttpClient httpClient;
    private BackoffStrategy backoffStrategy;
    private BinanceWebSocketClient client;

    @BeforeEach
    void setUp() {
        properties = new BinanceProperties();
        properties.setWatchdogTimeout(Duration.ofMinutes(3));
        parser = mock(BinanceStreamParser.class);
        listener = mock(MarketDataStreamListener.class);
        httpClient = mock(HttpClient.class);
        backoffStrategy = mock(BackoffStrategy.class);
        client =
                new BinanceWebSocketClient(
                        properties, parser, listener, httpClient, backoffStrategy);
    }

    @Test
    void shouldReplyPongImmediatelyOnPingFrameAndReturnCompletionStage() {
        WebSocket mockSocket = mock(WebSocket.class);
        CompletableFuture<WebSocket> pongFuture = new CompletableFuture<>();
        when(mockSocket.sendPong(any())).thenReturn(pongFuture);
        setActiveSocket(client, mockSocket);

        BinanceWebSocketClient.StreamWebSocketListener wsListener =
                client.new StreamWebSocketListener(false);

        ByteBuffer pingBuffer = ByteBuffer.wrap(new byte[] {1, 2, 3});
        CompletionStage<?> stage = wsListener.onPing(mockSocket, pingBuffer);

        assertThat(stage).isSameAs(pongFuture);
        verify(mockSocket).sendPong(pingBuffer);
        verify(mockSocket).request(1);
    }

    @Test
    void shouldReplyPongWhenCandidateReceivesPing() {
        WebSocket candidateSocket = mock(WebSocket.class);
        CompletableFuture<WebSocket> pongFuture = new CompletableFuture<>();
        when(candidateSocket.sendPong(any())).thenReturn(pongFuture);

        BinanceWebSocketClient.StreamWebSocketListener candidateListener =
                client.new StreamWebSocketListener(true);

        ByteBuffer pingBuffer = ByteBuffer.wrap(new byte[] {4, 5, 6});
        CompletionStage<?> stage = candidateListener.onPing(candidateSocket, pingBuffer);

        assertThat(stage).isSameAs(pongFuture);
        verify(candidateSocket).sendPong(pingBuffer);
        verify(candidateSocket).request(1);
    }

    @Test
    void shouldNotReplyPongWhenInactiveSocketReceivesPing() {
        WebSocket oldSocket = mock(WebSocket.class);
        WebSocket activeSocket = mock(WebSocket.class);
        setActiveSocket(client, activeSocket);

        BinanceWebSocketClient.StreamWebSocketListener oldListener =
                client.new StreamWebSocketListener(false);

        ByteBuffer pingBuffer = ByteBuffer.wrap(new byte[] {7, 8, 9});
        CompletionStage<?> stage = oldListener.onPing(oldSocket, pingBuffer);

        assertThat(stage).isNull();
        verify(oldSocket, never()).sendPong(any());
        verify(oldSocket).request(1);
    }

    @Test
    void shouldUpdateLastMessageTimeOnPong() {
        WebSocket mockSocket = mock(WebSocket.class);
        setActiveSocket(client, mockSocket);

        BinanceWebSocketClient.StreamWebSocketListener wsListener =
                client.new StreamWebSocketListener(false);

        ByteBuffer pongBuffer = ByteBuffer.wrap(new byte[] {1, 2, 3});
        Instant before = Instant.now().minusSeconds(5);
        setLastMessageTime(client, before);

        wsListener.onPong(mockSocket, pongBuffer);

        assertThat(client.getLastMessageTime()).isAfter(before);
        verify(mockSocket).request(1);
    }

    @Test
    void shouldCutoverActiveSocketAndClosePreviousOnFirstValidCompleteRolloverMessage() {
        WebSocket oldSocket = mock(WebSocket.class);
        WebSocket newSocket = mock(WebSocket.class);
        setActiveSocket(client, oldSocket);

        BinanceWebSocketClient.StreamWebSocketListener rolloverListener =
                client.new StreamWebSocketListener(true);
        rolloverListener.onOpen(newSocket);

        String probeMessage = "{\"stream\":\"btcusdt@trade\",\"data\":{}}";
        when(parser.isValidFrame(probeMessage)).thenReturn(true);

        rolloverListener.onText(newSocket, probeMessage, true);

        // Verify active socket pointer was swapped to newSocket
        assertThat(client.getActiveSocket()).isSameAs(newSocket);

        // Verify oldSocket was closed cleanly with status 1000 ("Rollover")
        verify(oldSocket).sendClose(WebSocket.NORMAL_CLOSURE, "Rollover");

        // Verify backoff strategy recorded connection
        verify(backoffStrategy).recordConnected();

        // Verify probe message was NOT dispatched to listener (avoids duplicate downstream writes)
        verify(parser, never()).parseAndDispatch(any(), any());
        verify(newSocket, atLeastOnce()).request(1);

        // Subsequent message on the now-active socket IS dispatched to listener
        String nextMessage = "{\"stream\":\"btcusdt@trade\",\"data\":{\"t\":1}}";
        when(parser.parseAndDispatch(eq(nextMessage), eq(listener))).thenReturn(true);
        rolloverListener.onText(newSocket, nextMessage, true);
        verify(parser).parseAndDispatch(eq(nextMessage), eq(listener));
    }

    @Test
    void shouldNotCutoverOnFragmentedRolloverMessage() {
        WebSocket oldSocket = mock(WebSocket.class);
        WebSocket newSocket = mock(WebSocket.class);
        setActiveSocket(client, oldSocket);

        BinanceWebSocketClient.StreamWebSocketListener rolloverListener =
                client.new StreamWebSocketListener(true);

        String partialChunk = "{\"stream\":\"btcusdt@trade\"";
        rolloverListener.onText(newSocket, partialChunk, false);

        // Active socket should remain oldSocket
        assertThat(client.getActiveSocket()).isSameAs(oldSocket);
        verify(oldSocket, never()).sendClose(any(Integer.class), any());
        verify(parser, never()).isValidFrame(any());
        verify(parser, never()).parseAndDispatch(any(), any());
        verify(newSocket).request(1);
    }

    @Test
    void shouldNotCutoverWhenRolloverMessageParsingFails() {
        WebSocket oldSocket = mock(WebSocket.class);
        WebSocket newSocket = mock(WebSocket.class);
        setActiveSocket(client, oldSocket);

        BinanceWebSocketClient.StreamWebSocketListener rolloverListener =
                client.new StreamWebSocketListener(true);

        String invalidMessage = "{\"error\":{\"code\":-1121}}";
        when(parser.isValidFrame(invalidMessage)).thenReturn(false);

        rolloverListener.onText(newSocket, invalidMessage, true);

        // Active socket should remain oldSocket because probe validation failed
        assertThat(client.getActiveSocket()).isSameAs(oldSocket);
        verify(oldSocket, never()).sendClose(any(Integer.class), any());
        verify(backoffStrategy, never()).recordConnected();
        verify(newSocket).request(1);
    }

    @Test
    void shouldIgnoreFramesFromOldSocketAfterRollover() {
        WebSocket oldSocket = mock(WebSocket.class);
        WebSocket newSocket = mock(WebSocket.class);
        setActiveSocket(client, newSocket);

        BinanceWebSocketClient.StreamWebSocketListener oldListener =
                client.new StreamWebSocketListener(false);

        String trailingMessage = "{\"stream\":\"btcusdt@trade\",\"data\":{\"trailing\":true}}";
        oldListener.onText(oldSocket, trailingMessage, true);

        // Should not parse messages from obsolete old socket
        verify(parser, never()).parseAndDispatch(eq(trailingMessage), any());
        verify(oldSocket).request(1);
    }

    @Test
    void shouldAbortSocketWhenSilenceExceedsWatchdogTimeout() {
        WebSocket mockSocket = mock(WebSocket.class);
        setActiveSocket(client, mockSocket);
        setRunning(client, true);

        // Set last message time to 4 minutes ago (> 3 minutes watchdog threshold)
        setLastMessageTime(client, Instant.now().minus(Duration.ofMinutes(4)));

        client.checkWatchdog();

        // Verify socket was aborted
        verify(mockSocket).abort();
        assertThat(client.getActiveSocket()).isNull();
    }

    @Test
    void shouldNotAbortSocketWhenSilenceIsWithinWatchdogTimeout() {
        WebSocket mockSocket = mock(WebSocket.class);
        setActiveSocket(client, mockSocket);
        setRunning(client, true);

        // Set last message time to 30 seconds ago
        setLastMessageTime(client, Instant.now().minusSeconds(30));

        client.checkWatchdog();

        // Verify socket was NOT aborted
        verify(mockSocket, never()).abort();
        assertThat(client.getActiveSocket()).isSameAs(mockSocket);
    }

    @Test
    void shouldStopCleanlyAndCloseActiveSocket() {
        WebSocket mockSocket = mock(WebSocket.class);
        setActiveSocket(client, mockSocket);
        setRunning(client, true);

        client.stop();

        assertThat(client.isRunning()).isFalse();
        assertThat(client.getActiveSocket()).isNull();
        verify(mockSocket).sendClose(eq(WebSocket.NORMAL_CLOSURE), any());
        verify(backoffStrategy).reset();
    }

    private void setActiveSocket(BinanceWebSocketClient client, WebSocket socket) {
        try {
            Field field = BinanceWebSocketClient.class.getDeclaredField("activeSocket");
            field.setAccessible(true);
            @SuppressWarnings("unchecked")
            AtomicReference<WebSocket> ref = (AtomicReference<WebSocket>) field.get(client);
            ref.set(socket);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    private void setLastMessageTime(BinanceWebSocketClient client, Instant time) {
        try {
            Field field = BinanceWebSocketClient.class.getDeclaredField("lastMessageTime");
            field.setAccessible(true);
            field.set(client, time);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    private void setRunning(BinanceWebSocketClient client, boolean running) {
        try {
            Field field = BinanceWebSocketClient.class.getDeclaredField("running");
            field.setAccessible(true);
            java.util.concurrent.atomic.AtomicBoolean ref =
                    (java.util.concurrent.atomic.AtomicBoolean) field.get(client);
            ref.set(running);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }
}
