package com.cryptoexchange.trading.kafka;

import com.cryptoexchange.common.constant.KafkaTopicConstants;
import com.cryptoexchange.common.event.DomainEvent;
import com.cryptoexchange.common.event.TradeExecutedEvent;
import com.cryptoexchange.trading.service.TradingDbProjection;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

@Component
public class TradingDbSyncConsumer {

    private final ObjectMapper objectMapper;
    private final TradingDbProjection projection;

    public TradingDbSyncConsumer(ObjectMapper objectMapper, TradingDbProjection projection) {
        this.objectMapper = objectMapper;
        this.projection = projection;
    }

    @KafkaListener(
            id = TradingDbProjection.CONSUMER_GROUP,
            topics = {KafkaTopicConstants.ORDER_EVENTS, KafkaTopicConstants.TRADES},
            containerFactory = "tradingDbSyncKafkaListenerContainerFactory",
            autoStartup = "${trading.kafka.db-sync.auto-startup:true}")
    public void onMessage(ConsumerRecord<String, byte[]> record) throws IOException {
        if (record.value() == null) {
            throw new IllegalArgumentException("Null payload on topic " + record.topic());
        }
        DomainEvent event = objectMapper.readValue(record.value(), DomainEvent.class);
        if (event == null
                || (event instanceof TradeExecutedEvent)
                        != KafkaTopicConstants.TRADES.equals(record.topic())) {
            throw new IllegalArgumentException("Unexpected event on topic " + record.topic());
        }
        projection.apply(event);
    }
}
