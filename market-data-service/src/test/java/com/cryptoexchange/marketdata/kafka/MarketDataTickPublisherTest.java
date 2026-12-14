package com.cryptoexchange.marketdata.kafka;

import static org.assertj.core.api.Assertions.assertThat;

import com.cryptoexchange.common.enums.CandleInterval;
import com.cryptoexchange.common.model.Symbol;
import com.cryptoexchange.marketdata.client.binance.config.BinanceProperties;
import com.cryptoexchange.marketdata.client.binance.parser.BinanceStreamParser;
import com.cryptoexchange.marketdata.domain.reference.ReferenceCandle;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.time.Instant;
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

    private static final Symbol BTC_USDT = Symbol.of("BTC_USDT");

    private final JsonSerializer<Object> serializer = new JsonSerializer<>();
    private final MockProducer<String, Object> producer =
            new MockProducer<>(true, new StringSerializer(), serializer);
    private final MarketDataTickPublisher publisher =
            new MarketDataTickPublisher(
                    new KafkaTemplate<>(new MockProducerFactory<>(() -> producer)));
    private final ObjectMapper objectMapper = new ObjectMapper();

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void publishesFormingAndClosedCandlesToMarketDataTicks(boolean closed) throws Exception {
        publisher.onCandle(
                new ReferenceCandle(
                        BTC_USDT,
                        CandleInterval.FIVE_MINUTES,
                        Instant.parse("2026-09-22T10:15:00Z"),
                        Instant.parse("2026-09-22T10:19:59.999Z"),
                        new BigDecimal("64500.00"),
                        new BigDecimal("65500.00"),
                        new BigDecimal("64000.00"),
                        new BigDecimal("65000.00"),
                        new BigDecimal("15.2"),
                        closed));

        JsonNode event = publishedTick();
        assertThat(event.get("eventType").asText()).isEqualTo("CANDLE_UPDATE");
        assertThat(event.get("interval").asText()).isEqualTo("5m");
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
