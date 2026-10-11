package com.cryptoexchange.marketdata.client.binance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.cryptoexchange.marketdata.client.binance.parser.BinanceStreamParser;
import com.cryptoexchange.marketdata.port.MarketDataStreamListener;
import java.net.http.WebSocket;
import java.nio.ByteBuffer;
import java.time.Instant;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class BinanceStreamSessionTest {

    private BinanceStreamParser parser;
    private MarketDataStreamListener listener;
    private Consumer<WebSocket> cutoverCallback;
    private BinanceStreamSession.DisconnectionHandler disconnectionHandler;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        parser = mock(BinanceStreamParser.class);
        listener = mock(MarketDataStreamListener.class);
        cutoverCallback = mock(Consumer.class);
        disconnectionHandler = mock(BinanceStreamSession.DisconnectionHandler.class);
    }

    @Test
    void shouldReplyPongImmediatelyOnPingFrameAndReturnCompletionStage() {
        WebSocket mockSocket = mock(WebSocket.class);
        CompletableFuture<WebSocket> pongFuture = new CompletableFuture<>();
        when(mockSocket.sendPong(any())).thenReturn(pongFuture);

        BinanceStreamSession session =
                new BinanceStreamSession(
                        parser,
                        listener,
                        () -> mockSocket,
                        false,
                        cutoverCallback,
                        disconnectionHandler);

        ByteBuffer pingBuffer = ByteBuffer.wrap(new byte[] {1, 2, 3});
        CompletionStage<?> stage = session.onPing(mockSocket, pingBuffer);

        assertThat(stage).isSameAs(pongFuture);
        verify(mockSocket).sendPong(pingBuffer);
        verify(mockSocket).request(1);
    }

    @Test
    void shouldReplyPongWhenCandidateReceivesPing() {
        WebSocket candidateSocket = mock(WebSocket.class);
        CompletableFuture<WebSocket> pongFuture = new CompletableFuture<>();
        when(candidateSocket.sendPong(any())).thenReturn(pongFuture);

        BinanceStreamSession candidateSession =
                new BinanceStreamSession(
                        parser, listener, () -> null, true, cutoverCallback, disconnectionHandler);

        ByteBuffer pingBuffer = ByteBuffer.wrap(new byte[] {4, 5, 6});
        CompletionStage<?> stage = candidateSession.onPing(candidateSocket, pingBuffer);

        assertThat(stage).isSameAs(pongFuture);
        verify(candidateSocket).sendPong(pingBuffer);
        verify(candidateSocket).request(1);
    }

    @Test
    void shouldNotReplyPongWhenInactiveSocketReceivesPing() {
        WebSocket oldSocket = mock(WebSocket.class);
        WebSocket activeSocket = mock(WebSocket.class);

        BinanceStreamSession session =
                new BinanceStreamSession(
                        parser,
                        listener,
                        () -> activeSocket,
                        false,
                        cutoverCallback,
                        disconnectionHandler);

        ByteBuffer pingBuffer = ByteBuffer.wrap(new byte[] {7, 8, 9});
        CompletionStage<?> stage = session.onPing(oldSocket, pingBuffer);

        assertThat(stage).isNull();
        verify(oldSocket, never()).sendPong(any());
        verify(oldSocket).request(1);
    }

    @Test
    void shouldUpdateLastMessageTimeOnPong() {
        WebSocket mockSocket = mock(WebSocket.class);
        BinanceStreamSession session =
                new BinanceStreamSession(
                        parser,
                        listener,
                        () -> mockSocket,
                        false,
                        cutoverCallback,
                        disconnectionHandler);

        ByteBuffer pongBuffer = ByteBuffer.wrap(new byte[] {1, 2, 3});
        Instant before = Instant.now().minusSeconds(5);
        session.setLastMessageTime(before);

        session.onPong(mockSocket, pongBuffer);

        assertThat(session.getLastMessageTime()).isAfter(before);
        verify(mockSocket).request(1);
    }

    @Test
    void shouldCutoverActiveSocketOnFirstValidCompleteRolloverMessage() {
        WebSocket oldSocket = mock(WebSocket.class);
        WebSocket newSocket = mock(WebSocket.class);
        AtomicReference<WebSocket> activeSocketRef = new AtomicReference<>(oldSocket);

        BinanceStreamSession candidateSession =
                new BinanceStreamSession(
                        parser,
                        listener,
                        activeSocketRef::get,
                        true,
                        cutoverCallback,
                        disconnectionHandler);
        candidateSession.onOpen(newSocket);

        String probeMessage = "{\"stream\":\"btcusdt@trade\",\"data\":{}}";
        when(parser.isValidFrame(probeMessage)).thenReturn(true);

        candidateSession.onText(newSocket, probeMessage, true);

        // Verify cutover callback was notified with the new socket
        verify(cutoverCallback).accept(newSocket);

        // Verify probe frame was NOT dispatched to listener (avoids duplicate downstream writes)
        verify(parser, never()).parseAndDispatch(any(), any());
        verify(newSocket, atLeastOnce()).request(1);

        // Simulate cutover completing on the active socket reference
        activeSocketRef.set(newSocket);

        // Subsequent message on the now-active session IS dispatched to listener
        String nextMessage = "{\"stream\":\"btcusdt@trade\",\"data\":{\"t\":1}}";
        when(parser.parseAndDispatch(eq(nextMessage), eq(listener))).thenReturn(true);
        candidateSession.onText(newSocket, nextMessage, true);
        verify(parser).parseAndDispatch(eq(nextMessage), eq(listener));
    }

    @Test
    void shouldNotCutoverOnFragmentedRolloverMessage() {
        WebSocket newSocket = mock(WebSocket.class);

        BinanceStreamSession candidateSession =
                new BinanceStreamSession(
                        parser, listener, () -> null, true, cutoverCallback, disconnectionHandler);

        String partialChunk = "{\"stream\":\"btcusdt@trade\"";
        candidateSession.onText(newSocket, partialChunk, false);

        verify(cutoverCallback, never()).accept(any());
        verify(parser, never()).isValidFrame(any());
        verify(parser, never()).parseAndDispatch(any(), any());
        verify(newSocket).request(1);
    }

    @Test
    void shouldNotCutoverWhenRolloverMessageParsingFails() {
        WebSocket newSocket = mock(WebSocket.class);

        BinanceStreamSession candidateSession =
                new BinanceStreamSession(
                        parser, listener, () -> null, true, cutoverCallback, disconnectionHandler);

        String invalidMessage = "{\"error\":{\"code\":-1121}}";
        when(parser.isValidFrame(invalidMessage)).thenReturn(false);

        candidateSession.onText(newSocket, invalidMessage, true);

        verify(cutoverCallback, never()).accept(any());
        verify(newSocket).request(1);
    }

    @Test
    void shouldIgnoreFramesFromOldSocketAfterRollover() {
        WebSocket oldSocket = mock(WebSocket.class);
        WebSocket newSocket = mock(WebSocket.class);

        BinanceStreamSession session =
                new BinanceStreamSession(
                        parser,
                        listener,
                        () -> newSocket,
                        false,
                        cutoverCallback,
                        disconnectionHandler);

        String trailingMessage = "{\"stream\":\"btcusdt@trade\",\"data\":{\"trailing\":true}}";
        session.onText(oldSocket, trailingMessage, true);

        // Should not parse messages from obsolete old socket
        verify(parser, never()).parseAndDispatch(eq(trailingMessage), any());
        verify(oldSocket).request(1);
    }

    @Test
    void shouldNotifyDisconnectionOnClose() {
        WebSocket mockSocket = mock(WebSocket.class);
        BinanceStreamSession session =
                new BinanceStreamSession(
                        parser,
                        listener,
                        () -> mockSocket,
                        false,
                        cutoverCallback,
                        disconnectionHandler);

        session.onClose(mockSocket, 1000, "Normal closure");

        verify(disconnectionHandler).handle(mockSocket, "code=1000, reason=Normal closure", null);
    }

    @Test
    void shouldNotifyDisconnectionOnError() {
        WebSocket mockSocket = mock(WebSocket.class);
        BinanceStreamSession session =
                new BinanceStreamSession(
                        parser,
                        listener,
                        () -> mockSocket,
                        false,
                        cutoverCallback,
                        disconnectionHandler);

        Throwable error = new RuntimeException("Connection reset");
        session.onError(mockSocket, error);

        verify(disconnectionHandler).handle(mockSocket, "error", error);
    }

    @Test
    void shouldAbortSocketWhenFrameExceedsMaxFrameSize() {
        WebSocket mockSocket = mock(WebSocket.class);
        BinanceStreamSession session =
                new BinanceStreamSession(
                        parser,
                        listener,
                        () -> mockSocket,
                        false,
                        cutoverCallback,
                        disconnectionHandler);

        String hugeChunk = "x".repeat(BinanceStreamSession.MAX_FRAME_SIZE + 10);
        session.onText(mockSocket, hugeChunk, false);

        verify(mockSocket).abort();
        verify(parser, never()).parseAndDispatch(any(), any());
    }

    @Test
    void shouldAssembleFragmentedTextFramesAcrossMultipleChunks() {
        WebSocket mockSocket = mock(WebSocket.class);
        BinanceStreamSession session =
                new BinanceStreamSession(
                        parser,
                        listener,
                        () -> mockSocket,
                        false,
                        cutoverCallback,
                        disconnectionHandler);

        session.onText(mockSocket, "{\"stream\":\"", false);
        session.onText(mockSocket, "btcusdt@trade\",", false);
        session.onText(mockSocket, "\"data\":{}}", true);

        verify(parser).parseAndDispatch("{\"stream\":\"btcusdt@trade\",\"data\":{}}", listener);
        verify(mockSocket, atLeastOnce()).request(1);
    }
}
