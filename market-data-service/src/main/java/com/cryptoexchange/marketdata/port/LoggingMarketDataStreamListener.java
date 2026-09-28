package com.cryptoexchange.marketdata.port;

import com.cryptoexchange.marketdata.domain.reference.ReferenceCandle;
import com.cryptoexchange.marketdata.domain.reference.ReferenceOrderBook;
import com.cryptoexchange.marketdata.domain.reference.ReferenceTicker;
import com.cryptoexchange.marketdata.domain.reference.ReferenceTrade;
import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.stereotype.Component;

/** Default fallback implementation that logs received market data stream events. */
@Component
@ConditionalOnMissingBean(
        value = MarketDataStreamListener.class,
        ignored = LoggingMarketDataStreamListener.class)
public class LoggingMarketDataStreamListener implements MarketDataStreamListener {

    private static final Logger log =
            LoggerFactory.getLogger(LoggingMarketDataStreamListener.class);

    @PostConstruct
    void warnFallbackActive() {
        log.warn(
                "LoggingMarketDataStreamListener is active — market data events are NOT being "
                        + "persisted or forwarded. Register a MarketDataStreamListener bean for production.");
    }

    @Override
    public void onTrade(ReferenceTrade trade) {
        log.debug("Received reference trade: {}", trade);
    }

    @Override
    public void onCandle(ReferenceCandle candle) {
        log.debug("Received reference candle: {}", candle);
    }

    @Override
    public void onTicker(ReferenceTicker ticker) {
        log.debug("Received reference ticker: {}", ticker);
    }

    @Override
    public void onOrderBook(ReferenceOrderBook orderBook) {
        log.debug(
                "Received reference order book: symbol={}, bids={}, asks={}",
                orderBook.symbol(),
                orderBook.bids().size(),
                orderBook.asks().size());
    }
}
