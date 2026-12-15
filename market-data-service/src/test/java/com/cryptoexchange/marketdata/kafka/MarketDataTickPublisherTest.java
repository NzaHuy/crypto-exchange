package com.cryptoexchange.marketdata.kafka;

import static org.assertj.core.api.Assertions.assertThat;

import com.cryptoexchange.marketdata.client.binance.config.BinanceProperties;
import com.cryptoexchange.marketdata.client.binance.parser.BinanceStreamParser;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.util.concurrent.RejectedExecutionException;
import org.apache.kafka.clients.producer.MockProducer;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.serialization.StringSerializer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.mock.MockProducerFactory;
import org.springframework.kafka.support.serializer.JsonSerializer;

class MarketDataTickPublisherTest {

    private final JsonSerializer<Object> serializer = new JsonSerializer<>();
    private final MockProducer<String, Object> producer =
            new MockProducer<>(true, new StringSerializer(), serializer);
    private final KafkaTemplate<String, Object> kafkaTemplate =
            new KafkaTemplate<>(new MockProducerFactory<>(() -> producer));
    private final SimpleMeterRegistry meterRegistry = new SimpleMeterRegistry();
    private final MarketDataTickPublisher publisher =
            new MarketDataTickPublisher(kafkaTemplate, Runnable::run, meterRegistry);
    private final ObjectMapper objectMapper = new ObjectMapper();

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void publishesFormingAndClosedCandlesToMarketDataTicks(boolean closed) throws Exception {
        assertThat(parseCandle(closed, publisher)).isTrue();

        JsonNode event = publishedTick();
        assertThat(event.get("eventType").asText()).isEqualTo("CANDLE_UPDATE");
        assertThat(event.get("interval").asText()).isEqualTo("5m");
        assertThat(event.get("timestamp").decimalValue()).isEqualByComparingTo("1672515782.136");
        assertThat(event.get("close").textValue()).isEqualTo("65000.00");
        assertThat(event.get("isClosed").booleanValue()).isEqualTo(closed);
    }

    @Test
    void publishesDepthSequenceAndOrderedLevelsToMarketDataTicks() throws Exception {
        BinanceStreamParser parser = new BinanceStreamParser(objectMapper, new BinanceProperties());
        boolean parsed =
                parser.parseAndDispatch(
                        """
                {"stream":"btcusdt@depth20@100ms","data":{"lastUpdateId":2048,
                 "bids":[["65000.00","0.1"],["64900.00","0.25"]],"asks":[]}}
                """,
                        publisher);

        assertThat(parsed).isTrue();
        JsonNode event = publishedTick();
        assertThat(event.get("eventType").asText()).isEqualTo("DEPTH_UPDATE");
        assertThat(event.get("lastUpdateId").asLong()).isEqualTo(2048);
        assertThat(event.get("bids"))
                .isEqualTo(
                        objectMapper.readTree(
                                """
                [{"price":"65000.00","quantity":"0.1"},{"price":"64900.00","quantity":"0.25"}]
                """));
        assertThat(event.get("asks")).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"depth5", "depth10@100ms"})
    void doesNotPublishShallowerSourceSnapshots(String stream) {
        BinanceStreamParser parser = new BinanceStreamParser(objectMapper, new BinanceProperties());

        boolean parsed =
                parser.parseAndDispatch(
                        """
                {"stream":"btcusdt@%s","data":{"lastUpdateId":2048,"bids":[],"asks":[]}}\
                """
                                .formatted(stream),
                        publisher);

        assertThat(parsed).isTrue();
        assertThat(producer.history()).isEmpty();
    }

    @Test
    void saturatedPublisherDoesNotBlockInboundDispatch() {
        MarketDataTickPublisher saturated =
                new MarketDataTickPublisher(
                        kafkaTemplate,
                        task -> {
                            throw new RejectedExecutionException("queue full");
                        },
                        meterRegistry);

        assertThat(parseCandle(false, saturated)).isTrue();
        assertThat(producer.history()).isEmpty();
        assertThat(meterRegistry.counter("marketdata.kafka.ticks.dropped").count()).isEqualTo(1.0);
    }

    private boolean parseCandle(boolean closed, MarketDataTickPublisher listener) {
        BinanceStreamParser parser = new BinanceStreamParser(objectMapper, new BinanceProperties());
        return parser.parseAndDispatch(
                """
                {
                  "stream":"btcusdt@kline_5m",
                  "data":{"E":1672515782136,"k":{
                    "t":1672515600000,"T":1672515899999,"i":"5m","o":"64500.00","h":"65500.00",
                    "l":"64000.00","c":"65000.00","v":"15.2","x":CLOSED
                  }}
                }\
                """
                        .replace("CLOSED", Boolean.toString(closed)),
                listener);
    }

    private JsonNode publishedTick() throws Exception {
        assertThat(producer.history()).hasSize(1);
        ProducerRecord<String, Object> record = producer.history().getFirst();
        assertThat(record.topic()).isEqualTo("marketdata.ticks");
        assertThat(record.key()).isEqualTo("BTC_USDT");
        JsonNode json = objectMapper.readTree(serializer.serialize(record.topic(), record.value()));
        assertThat(json.get("symbol").asText()).isEqualTo("BTC_USDT");
        return json;
    }
}
