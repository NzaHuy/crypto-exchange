package com.cryptoexchange.marketdata.port;

import com.cryptoexchange.marketdata.domain.reference.ReferenceCandle;
import com.cryptoexchange.marketdata.domain.reference.ReferenceOrderBook;
import com.cryptoexchange.marketdata.domain.reference.ReferenceTicker;
import com.cryptoexchange.marketdata.domain.reference.ReferenceTrade;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Component;

/**
 * Composite dispatcher that broadcasts inbound market data stream events to all registered {@link
 * MarketDataStreamListener} beans.
 *
 * <p>Annotated with {@link Primary} to serve as the default injection candidate for {@code
 * BinanceWebSocketClient}, while isolating individual listener failures.
 */
@Component
@Primary
public class CompositeMarketDataStreamListener implements MarketDataStreamListener {

    private static final Logger log =
            LoggerFactory.getLogger(CompositeMarketDataStreamListener.class);

    private final List<MarketDataStreamListener> listeners;

    public CompositeMarketDataStreamListener(List<MarketDataStreamListener> candidateListeners) {
        Objects.requireNonNull(candidateListeners, "candidateListeners must not be null");
        this.listeners =
                candidateListeners.stream()
                        .filter(l -> !(l instanceof CompositeMarketDataStreamListener))
                        .toList();
        log.info(
                "Initialized CompositeMarketDataStreamListener with {} delegate listener(s): {}",
                this.listeners.size(),
                this.listeners.stream().map(l -> l.getClass().getSimpleName()).toList());
    }

    public List<MarketDataStreamListener> getDelegates() {
        return Collections.unmodifiableList(listeners);
    }

    @Override
    public void onTrade(ReferenceTrade trade) {
        dispatch("onTrade", listener -> listener.onTrade(trade));
    }

    @Override
    public void onCandle(ReferenceCandle candle) {
        dispatch("onCandle", listener -> listener.onCandle(candle));
    }

    @Override
    public void onTicker(ReferenceTicker ticker) {
        dispatch("onTicker", listener -> listener.onTicker(ticker));
    }

    @Override
    public void onOrderBook(ReferenceOrderBook orderBook) {
        dispatch("onOrderBook", listener -> listener.onOrderBook(orderBook));
    }

    private void dispatch(String eventName, Consumer<MarketDataStreamListener> action) {
        for (MarketDataStreamListener listener : listeners) {
            try {
                action.accept(listener);
            } catch (Exception e) {
                log.error(
                        "Error dispatching {} to {}: {}",
                        eventName,
                        listener.getClass().getSimpleName(),
                        e.getMessage(),
                        e);
            }
        }
    }
}
