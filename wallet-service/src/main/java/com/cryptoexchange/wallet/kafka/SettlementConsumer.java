package com.cryptoexchange.wallet.kafka;

import com.cryptoexchange.common.constant.KafkaTopicConstants;
import com.cryptoexchange.common.event.DomainEvent;
import com.cryptoexchange.common.event.OrderTerminationEvent;
import com.cryptoexchange.common.event.TradeExecutedEvent;
import com.cryptoexchange.wallet.service.SettlementService;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.ObjectReader;
import java.io.IOException;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/** Routes matching engine events to the transactional wallet settlement service. */
@Component
public class SettlementConsumer {

    private final ObjectReader eventReader;
    private final SettlementService settlementService;

    public SettlementConsumer(ObjectMapper objectMapper, SettlementService settlementService) {
        this.eventReader = objectMapper.readerFor(DomainEvent.class);
        this.settlementService = settlementService;
    }

    @KafkaListener(
            groupId = SettlementService.CONSUMER_GROUP,
            topics = {KafkaTopicConstants.TRADES, KafkaTopicConstants.ORDER_EVENTS},
            containerFactory = "settlementKafkaListenerContainerFactory")
    public void onEvent(ConsumerRecord<String, byte[]> record) throws IOException {
        if (record.value() == null) {
            throw new IllegalArgumentException("Null payload on topic " + record.topic());
        }
        DomainEvent event = eventReader.readValue(record.value());
        if (event == null) {
            throw new IllegalArgumentException("Null event on topic " + record.topic());
        }
        switch (event) {
            case TradeExecutedEvent trade -> settlementService.settle(trade);
            case OrderTerminationEvent termination -> settlementService.terminate(termination);
            default -> {
                // Other order lifecycle events do not move balances.
            }
        }
    }
}
