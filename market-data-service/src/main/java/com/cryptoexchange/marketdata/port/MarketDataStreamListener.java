package com.cryptoexchange.marketdata.port;

import com.cryptoexchange.marketdata.domain.reference.ReferenceCandle;
import com.cryptoexchange.marketdata.domain.reference.ReferenceOrderBook;
import com.cryptoexchange.marketdata.domain.reference.ReferenceTicker;
import com.cryptoexchange.marketdata.domain.reference.ReferenceTrade;

/** Port interface for receiving normalized external market data streams. */
public interface MarketDataStreamListener {

    void onTrade(ReferenceTrade trade);

    void onCandle(ReferenceCandle candle);

    void onTicker(ReferenceTicker ticker);

    void onOrderBook(ReferenceOrderBook orderBook);
}
