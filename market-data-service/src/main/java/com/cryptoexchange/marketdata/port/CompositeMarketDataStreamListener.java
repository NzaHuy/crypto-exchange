package com.cryptoexchange.marketdata.port;

import com.cryptoexchange.marketdata.domain.reference.ReferenceCandle;
import com.cryptoexchange.marketdata.domain.reference.ReferenceOrderBook;
import com.cryptoexchange.marketdata.domain.reference.ReferenceTicker;
import com.cryptoexchange.marketdata.domain.reference.ReferenceTrade;
import java.util.List;
import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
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

    @Autowired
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
        return java.util.Collections.unmodifiableList(listeners);
    }

    @Override
    public void onTrade(ReferenceTrade trade) {
        for (MarketDataStreamListener listener : listeners) {
            try {
                listener.onTrade(trade);
            } catch (Exception e) {
                log.error(
                        "Error dispatching onTrade to {}: {}",
                        listener.getClass().getSimpleName(),
                        e.getMessage(),
                        e);
            }
        }
    }

    @Override
    public void onCandle(ReferenceCandle candle) {
        for (MarketDataStreamListener listener : listeners) {
            try {
                listener.onCandle(candle);
            } catch (Exception e) {
                log.error(
                        "Error dispatching onCandle to {}: {}",
                        listener.getClass().getSimpleName(),
                        e.getMessage(),
                        e);
            }
        }
    }

    @Override
    public void onTicker(ReferenceTicker ticker) {
        for (MarketDataStreamListener listener : listeners) {
            try {
                listener.onTicker(ticker);
            } catch (Exception e) {
                log.error(
                        "Error dispatching onTicker to {}: {}",
                        listener.getClass().getSimpleName(),
                        e.getMessage(),
                        e);
            }
        }
    }

    @Override
    public void onOrderBook(ReferenceOrderBook orderBook) {
        for (MarketDataStreamListener listener : listeners) {
            try {
                listener.onOrderBook(orderBook);
            } catch (Exception e) {
                log.error(
                        "Error dispatching onOrderBook to {}: {}",
                        listener.getClass().getSimpleName(),
                        e.getMessage(),
                        e);
            }
        }
    }
}
