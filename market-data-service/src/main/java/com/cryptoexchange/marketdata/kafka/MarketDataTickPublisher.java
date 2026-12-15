package com.cryptoexchange.marketdata.kafka;

import com.cryptoexchange.common.constant.KafkaTopicConstants;
import com.cryptoexchange.common.event.CandleUpdateEvent;
import com.cryptoexchange.common.event.DepthUpdateEvent;
import com.cryptoexchange.common.event.DomainEvent;
import com.cryptoexchange.common.model.Symbol;
import com.cryptoexchange.marketdata.domain.reference.PriceLevel;
import com.cryptoexchange.marketdata.domain.reference.ReferenceCandle;
import com.cryptoexchange.marketdata.domain.reference.ReferenceOrderBook;
import com.cryptoexchange.marketdata.domain.reference.ReferenceTicker;
import com.cryptoexchange.marketdata.domain.reference.ReferenceTrade;
import com.cryptoexchange.marketdata.port.MarketDataStreamListener;
import io.micrometer.context.ContextSnapshot;
import io.micrometer.context.ContextSnapshotFactory;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;

/** Publishes live reference candle and order book updates for public streams. */
@Component
public class MarketDataTickPublisher implements MarketDataStreamListener {

    private static final Logger log = LoggerFactory.getLogger(MarketDataTickPublisher.class);

    private static final int PUBLIC_DEPTH_LEVELS = 20;

    private final KafkaTemplate<String, Object> kafkaTemplate;
    private final Executor publishingExecutor;
    private final Counter droppedTicks;
    private final ContextSnapshotFactory contextSnapshots =
            ContextSnapshotFactory.builder().build();

    public MarketDataTickPublisher(
            KafkaTemplate<String, Object> kafkaTemplate,
            @Qualifier("marketDataPublishingExecutor") Executor publishingExecutor,
            MeterRegistry meterRegistry) {
        this.kafkaTemplate =
                Objects.requireNonNull(kafkaTemplate, "kafkaTemplate must not be null");
        this.publishingExecutor =
                Objects.requireNonNull(publishingExecutor, "publishingExecutor must not be null");
        this.droppedTicks = meterRegistry.counter("marketdata.kafka.ticks.dropped");
    }

    @Override
    public void onTrade(ReferenceTrade trade) {}

    @Override
    public void onTicker(ReferenceTicker ticker) {}

    @Override
    public void onCandle(ReferenceCandle candle) {
        publish(
                candle.symbol(),
                new CandleUpdateEvent(
                        UUID.randomUUID(),
                        candle.timestamp(),
                        null,
                        candle.symbol(),
                        candle.interval(),
                        candle.openTime(),
                        candle.closeTime(),
                        candle.open(),
                        candle.high(),
                        candle.low(),
                        candle.close(),
                        candle.volume(),
                        candle.isClosed()));
    }

    @Override
    public void onOrderBook(ReferenceOrderBook orderBook) {
        if (orderBook.depthLimit() < PUBLIC_DEPTH_LEVELS) {
            return;
        }
        publish(
                orderBook.symbol(),
                new DepthUpdateEvent(
                        UUID.randomUUID(),
                        orderBook.timestamp(),
                        null,
                        orderBook.symbol(),
                        orderBook.lastUpdateId(),
                        toEventLevels(orderBook.bids()),
                        toEventLevels(orderBook.asks())));
    }

    private void publish(Symbol symbol, DomainEvent event) {
        ContextSnapshot context = contextSnapshots.captureAll();
        try {
            publishingExecutor.execute(context.wrap(() -> send(symbol, event)));
        } catch (RejectedExecutionException rejected) {
            droppedTicks.increment();
        }
    }

    private void send(Symbol symbol, DomainEvent event) {
        try {
            kafkaTemplate
                    .send(KafkaTopicConstants.MARKET_DATA_TICKS, symbol.value(), event)
                    .whenComplete(
                            (result, failure) -> {
                                if (failure != null) {
                                    logSendFailure(symbol, event, failure);
                                }
                            });
        } catch (RuntimeException failure) {
            logSendFailure(symbol, event, failure);
        }
    }

    private static void logSendFailure(Symbol symbol, DomainEvent event, Throwable failure) {
        log.warn(
                "Failed to publish {} for {}: {}",
                event.getClass().getSimpleName(),
                symbol,
                failure.getMessage());
    }

    private static List<DepthUpdateEvent.Level> toEventLevels(List<PriceLevel> levels) {
        return levels.stream()
                .map(level -> new DepthUpdateEvent.Level(level.price(), level.quantity()))
                .toList();
    }
}
