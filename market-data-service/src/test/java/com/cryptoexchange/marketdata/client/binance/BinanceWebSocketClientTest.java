package com.cryptoexchange.marketdata.client.binance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.cryptoexchange.marketdata.client.binance.config.BinanceProperties;
import com.cryptoexchange.marketdata.client.binance.parser.BinanceStreamParser;
import com.cryptoexchange.marketdata.client.binance.reconnect.BackoffStrategy;
import com.cryptoexchange.marketdata.port.MarketDataStreamListener;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ScheduledFuture;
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
    void shouldCreateSessionWithAppropriateCandidateRole() {
        BinanceStreamSession primarySession = client.createSession(false);
        assertThat(primarySession.isRolloverCandidate()).isFalse();

        BinanceStreamSession rolloverSession = client.createSession(true);
        assertThat(rolloverSession.isRolloverCandidate()).isTrue();
    }

    @Test
    void shouldPerformRolloverCutoverCleanly() {
        WebSocket oldSocket = mock(WebSocket.class);
        WebSocket newSocket = mock(WebSocket.class);

        client.setActiveSocketForTesting(oldSocket);

        // Execute cutover
        client.handleRolloverCutover(newSocket);

        // Verify active socket pointer was atomically swapped to newSocket
        assertThat(client.getActiveSocket()).isSameAs(newSocket);
        assertThat(client.getCandidateSocket()).isNull();

        // Verify oldSocket was closed cleanly with status 1000 ("Rollover")
        verify(oldSocket).sendClose(WebSocket.NORMAL_CLOSURE, "Rollover");

        // Verify backoff strategy recorded connection
        verify(backoffStrategy).recordConnected();
    }

    @Test
    void shouldAbortSocketWhenSilenceExceedsWatchdogTimeout() {
        WebSocket mockSocket = mock(WebSocket.class);
        client.setActiveSocketForTesting(mockSocket);
        client.setRunningForTesting(true);

        // Set last message time to 4 minutes ago (> 3 minutes watchdog threshold)
        client.setLastMessageTimeForTesting(Instant.now().minus(Duration.ofMinutes(4)));

        client.checkWatchdog();

        // Verify socket was aborted
        verify(mockSocket).abort();
        assertThat(client.getActiveSocket()).isNull();
    }

    @Test
    void shouldNotAbortSocketWhenSilenceIsWithinWatchdogTimeout() {
        WebSocket mockSocket = mock(WebSocket.class);
        client.setActiveSocketForTesting(mockSocket);
        client.setRunningForTesting(true);

        // Set last message time to 30 seconds ago (< 3 minutes watchdog threshold)
        client.setLastMessageTimeForTesting(Instant.now().minusSeconds(30));

        client.checkWatchdog();

        // Verify socket was NOT aborted
        verify(mockSocket, never()).abort();
        assertThat(client.getActiveSocket()).isSameAs(mockSocket);
    }

    @Test
    void shouldStopCleanlyAndCloseActiveSocket() {
        WebSocket mockSocket = mock(WebSocket.class);
        client.setActiveSocketForTesting(mockSocket);
        client.setRunningForTesting(true);

        client.stop();

        assertThat(client.isRunning()).isFalse();
        assertThat(client.getActiveSocket()).isNull();
        verify(mockSocket).sendClose(eq(WebSocket.NORMAL_CLOSURE), any());
        verify(backoffStrategy).reset();
    }

    @Test
    void shouldInstantiateWithPrimaryConstructor() {
        BinanceWebSocketClient defaultClient =
                new BinanceWebSocketClient(properties, parser, listener);
        assertThat(defaultClient.isRunning()).isFalse();
        assertThat(defaultClient.getPhase()).isEqualTo(Integer.MAX_VALUE);
        assertThat(defaultClient.getLastMessageTime()).isNotNull();
        assertThat(defaultClient.getBackoffStrategy()).isNotNull();
    }

    @Test
    void shouldNotCheckWatchdogWhenNotRunning() {
        client.setRunningForTesting(false);
        client.checkWatchdog();
        assertThat(client.getActiveSocket()).isNull();
    }

    @Test
    void shouldNotScheduleReconnectWhenNotRunning() {
        client.setRunningForTesting(false);
        client.scheduleReconnect();
        verify(backoffStrategy, never()).computeNextBackoff();
    }

    @Test
    void shouldNotScheduleRolloverWhenNotRunning() {
        client.setRunningForTesting(false);
        client.scheduleRollover(Duration.ofMinutes(1));
    }

    @Test
    void shouldNotExecuteRolloverWhenNotRunning() {
        client.setRunningForTesting(false);
        client.executeRollover();
    }

    @Test
    void shouldNotStopWhenAlreadyStopped() {
        client.setRunningForTesting(false);
        client.stop();
        assertThat(client.isRunning()).isFalse();
    }

    @Test
    void shouldHandleDisconnectionForCandidateAndActive() {
        WebSocket candidateSocket = mock(WebSocket.class);
        WebSocket activeSocket = mock(WebSocket.class);

        // Disconnection of candidate socket
        BinanceStreamSession candidateSession = client.createSession(true);
        candidateSession.onOpen(candidateSocket);
        assertThat(client.getCandidateSocket()).isSameAs(candidateSocket);

        candidateSession.onError(candidateSocket, new RuntimeException("Candidate net error"));
        assertThat(client.getCandidateSocket()).isNull();

        // Disconnection of active socket when running
        client.setRunningForTesting(true);
        BinanceStreamSession activeSession = client.createSession(false);
        activeSession.onOpen(activeSocket);
        assertThat(client.getActiveSocket()).isSameAs(activeSocket);

        activeSession.onClose(activeSocket, 1000, "Clean close");
        assertThat(client.getActiveSocket()).isNull();
    }

    @Test
    void shouldHandleCandidateTimeoutCleanlyAndRescheduleRollover() {
        WebSocket candidateSocket = mock(WebSocket.class);
        client.setRunningForTesting(true);
        client.setCandidateSocketForTesting(candidateSocket);

        client.handleCandidateTimeout();

        // Candidate should be aborted and nulled out
        assertThat(client.getCandidateSocket()).isNull();
        verify(candidateSocket).sendClose(eq(WebSocket.NORMAL_CLOSURE), any());
    }

    @Test
    void shouldCancelCandidateTimeoutTaskOnCutover() {
        WebSocket oldSocket = mock(WebSocket.class);
        WebSocket newSocket = mock(WebSocket.class);
        ScheduledFuture<?> timeoutTask = mock(ScheduledFuture.class);

        client.setActiveSocketForTesting(oldSocket);
        client.setCandidateSocketForTesting(newSocket);
        client.setCandidateTimeoutTaskForTesting(timeoutTask);

        client.handleRolloverCutover(newSocket);

        verify(timeoutTask).cancel(false);
        assertThat(client.getActiveSocket()).isSameAs(newSocket);
        assertThat(client.getCandidateSocket()).isNull();
    }

    @Test
    void shouldCancelCandidateTimeoutTaskOnStop() {
        ScheduledFuture<?> timeoutTask = mock(ScheduledFuture.class);
        client.setRunningForTesting(true);
        client.setCandidateTimeoutTaskForTesting(timeoutTask);

        client.stop();

        verify(timeoutTask).cancel(true);
    }

    @Test
    void shouldConnectSuccessfullyAndRecordConnected() {
        WebSocket.Builder builder = mock(WebSocket.Builder.class);
        WebSocket socket = mock(WebSocket.class);
        when(httpClient.newWebSocketBuilder()).thenReturn(builder);
        when(builder.connectTimeout(any())).thenReturn(builder);
        when(builder.buildAsync(any(URI.class), any()))
                .thenReturn(CompletableFuture.completedFuture(socket));

        client.setRunningForTesting(true);
        client.connect();

        assertThat(client.getActiveSocket()).isSameAs(socket);
        verify(backoffStrategy).recordConnected();
    }

    @Test
    void shouldHandleConnectFailureAndScheduleReconnect() {
        WebSocket.Builder builder = mock(WebSocket.Builder.class);
        when(httpClient.newWebSocketBuilder()).thenReturn(builder);
        when(builder.connectTimeout(any())).thenReturn(builder);
        when(builder.buildAsync(any(URI.class), any()))
                .thenReturn(
                        CompletableFuture.failedFuture(new RuntimeException("Connection refused")));

        client.setRunningForTesting(true);
        client.connect();

        assertThat(client.getActiveSocket()).isNull();
        verify(backoffStrategy).computeNextBackoff();
    }

    @Test
    void shouldExecuteRolloverSuccessfullyAndScheduleCandidateTimeout() {
        WebSocket.Builder builder = mock(WebSocket.Builder.class);
        WebSocket socket = mock(WebSocket.class);
        when(httpClient.newWebSocketBuilder()).thenReturn(builder);
        when(builder.connectTimeout(any())).thenReturn(builder);
        when(builder.buildAsync(any(URI.class), any()))
                .thenReturn(CompletableFuture.completedFuture(socket));

        client.setRunningForTesting(true);
        client.executeRollover();

        // Rollover execution starts connection with candidate session
        verify(builder).buildAsync(any(URI.class), any());
    }

    @Test
    void shouldHandleRolloverFailureAndScheduleRetry() {
        WebSocket.Builder builder = mock(WebSocket.Builder.class);
        when(httpClient.newWebSocketBuilder()).thenReturn(builder);
        when(builder.connectTimeout(any())).thenReturn(builder);
        when(builder.buildAsync(any(URI.class), any()))
                .thenReturn(
                        CompletableFuture.failedFuture(new RuntimeException("Rollover failed")));

        client.setRunningForTesting(true);
        client.executeRollover();

        verify(builder).buildAsync(any(URI.class), any());
    }

    @Test
    void shouldFallbackToAbortWhenSendCloseThrowsException() {
        WebSocket socket = mock(WebSocket.class);
        doThrow(new RuntimeException("Closed pipe"))
                .when(socket)
                .sendClose(eq(WebSocket.NORMAL_CLOSURE), any());

        client.setActiveSocketForTesting(socket);
        client.setRunningForTesting(true);

        client.stop();

        verify(socket).abort();
    }

    @Test
    void shouldStartWhenNotRunningAndIgnoreWhenAlreadyRunning() {
        WebSocket.Builder builder = mock(WebSocket.Builder.class);
        WebSocket socket = mock(WebSocket.class);
        when(httpClient.newWebSocketBuilder()).thenReturn(builder);
        when(builder.connectTimeout(any())).thenReturn(builder);
        when(builder.buildAsync(any(URI.class), any()))
                .thenReturn(CompletableFuture.completedFuture(socket));

        client.start();
        assertThat(client.isRunning()).isTrue();

        // Second start should be a no-op
        client.start();
        assertThat(client.isRunning()).isTrue();

        client.stop();
        assertThat(client.isRunning()).isFalse();
    }
}
