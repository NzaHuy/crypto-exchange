package com.cryptoexchange.marketdata.client.binance;

import com.cryptoexchange.marketdata.client.binance.parser.BinanceStreamParser;
import com.cryptoexchange.marketdata.port.MarketDataStreamListener;
import java.net.http.WebSocket;
import java.nio.ByteBuffer;
import java.time.Instant;
import java.util.Objects;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Deep module encapsulating the protocol framing and stream session of a single Binance WebSocket
 * connection.
 *
 * <p>Handles text frame assembly across chunked fragments, immediate Pong responses to Ping frames,
 * liveness activity timestamp tracking, rollover candidate probe verification, and dispatches
 * normalized events.
 */
public class BinanceStreamSession implements WebSocket.Listener {

    private static final Logger log = LoggerFactory.getLogger(BinanceStreamSession.class);

    @FunctionalInterface
    public interface DisconnectionHandler {
        void handle(WebSocket webSocket, String reason, Throwable error);
    }

    private final BinanceStreamParser parser;
    private final MarketDataStreamListener listener;
    private final Supplier<WebSocket> activeSocketSupplier;
    private final AtomicBoolean isRolloverCandidate;
    private final Consumer<WebSocket> onOpenCallback;
    private final Consumer<Instant> onActivityCallback;
    private final Consumer<WebSocket> onCutoverCallback;
    private final DisconnectionHandler disconnectionHandler;

    public static final int MAX_FRAME_SIZE = 2 * 1024 * 1024; // 2MB frame buffer ceiling

    /**
     * Buffer assembling fragmented WebSocket text frames. Thread-safe because each
     * BinanceStreamSession is bound to a single WebSocket connection, and the java.net.http spec
     * guarantees sequential invocations of onText for a given connection.
     */
    private final StringBuilder textBuffer = new StringBuilder();

    private volatile Instant lastMessageTime = Instant.now();

    public BinanceStreamSession(
            BinanceStreamParser parser,
            MarketDataStreamListener listener,
            Supplier<WebSocket> activeSocketSupplier,
            boolean isRolloverCandidate,
            Consumer<WebSocket> onOpenCallback,
            Consumer<Instant> onActivityCallback,
            Consumer<WebSocket> onCutoverCallback,
            DisconnectionHandler disconnectionHandler) {
        this.parser = Objects.requireNonNull(parser, "parser cannot be null");
        this.listener = Objects.requireNonNull(listener, "listener cannot be null");
        this.activeSocketSupplier =
                Objects.requireNonNull(activeSocketSupplier, "activeSocketSupplier cannot be null");
        this.isRolloverCandidate = new AtomicBoolean(isRolloverCandidate);
        this.onOpenCallback = onOpenCallback;
        this.onActivityCallback = onActivityCallback;
        this.onCutoverCallback = onCutoverCallback;
        this.disconnectionHandler = disconnectionHandler;
    }

    /** Convenience constructor for testing and callers with no lifecycle callbacks. */
    public BinanceStreamSession(
            BinanceStreamParser parser,
            MarketDataStreamListener listener,
            Supplier<WebSocket> activeSocketSupplier,
            boolean isRolloverCandidate,
            Consumer<WebSocket> onCutoverCallback,
            DisconnectionHandler disconnectionHandler) {
        this(
                parser,
                listener,
                activeSocketSupplier,
                isRolloverCandidate,
                null,
                null,
                onCutoverCallback,
                disconnectionHandler);
    }

    @Override
    public void onOpen(WebSocket webSocket) {
        Objects.requireNonNull(webSocket, "webSocket cannot be null");
        if (onOpenCallback != null) {
            onOpenCallback.accept(webSocket);
        }
        webSocket.request(1);
    }

    @Override
    public CompletionStage<?> onText(WebSocket webSocket, CharSequence data, boolean last) {
        Objects.requireNonNull(webSocket, "webSocket cannot be null");
        boolean isActive = (webSocket == activeSocketSupplier.get());
        boolean isCandidate = isRolloverCandidate.get();

        if (isActive || isCandidate) {
            recordActivity();

            if (textBuffer.length() + data.length() > MAX_FRAME_SIZE) {
                log.warn(
                        "WebSocket text frame exceeded maximum allowed size of {} bytes. "
                                + "Aborting socket to prevent memory exhaustion.",
                        MAX_FRAME_SIZE);
                textBuffer.setLength(0);
                webSocket.abort();
                return null;
            }

            textBuffer.append(data);

            if (last) {
                String fullMessage = textBuffer.toString();
                textBuffer.setLength(0);

                // Cutover on first valid frame probe without duplicate dispatch to listener
                if (isCandidate) {
                    boolean validMessage = parser.isValidFrame(fullMessage);
                    if (validMessage && isRolloverCandidate.compareAndSet(true, false)) {
                        if (onCutoverCallback != null) {
                            onCutoverCallback.accept(webSocket);
                        }
                    }
                } else if (isActive) {
                    parser.parseAndDispatch(fullMessage, listener);
                }
            }
        }

        webSocket.request(1);
        return null;
    }

    @Override
    public CompletionStage<?> onPing(WebSocket webSocket, ByteBuffer message) {
        Objects.requireNonNull(webSocket, "webSocket cannot be null");
        webSocket.request(1);
        if (webSocket == activeSocketSupplier.get() || isRolloverCandidate.get()) {
            recordActivity();
            log.debug("Received ping from Binance, replying with pong immediately");
            return webSocket.sendPong(message);
        }
        return null;
    }

    @Override
    public CompletionStage<?> onPong(WebSocket webSocket, ByteBuffer message) {
        Objects.requireNonNull(webSocket, "webSocket cannot be null");
        if (webSocket == activeSocketSupplier.get()) {
            recordActivity();
            log.debug("Received pong from Binance");
        }
        webSocket.request(1);
        return null;
    }

    @Override
    public CompletionStage<?> onClose(WebSocket webSocket, int statusCode, String reason) {
        if (disconnectionHandler != null) {
            disconnectionHandler.handle(
                    webSocket, "code=" + statusCode + ", reason=" + reason, null);
        }
        return null;
    }

    @Override
    public void onError(WebSocket webSocket, Throwable error) {
        if (disconnectionHandler != null) {
            disconnectionHandler.handle(webSocket, "error", error);
        }
    }

    private void recordActivity() {
        this.lastMessageTime = Instant.now();
        if (onActivityCallback != null) {
            onActivityCallback.accept(lastMessageTime);
        }
    }

    public Instant getLastMessageTime() {
        return lastMessageTime;
    }

    public void setLastMessageTime(Instant lastMessageTime) {
        this.lastMessageTime = lastMessageTime;
    }

    public boolean isRolloverCandidate() {
        return isRolloverCandidate.get();
    }
}
