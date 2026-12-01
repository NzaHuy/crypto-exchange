package com.cryptoexchange.trading.config;

import com.cryptoexchange.common.command.OrderCommand;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.LinkedHashMap;
import java.util.Map;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.serialization.ByteArraySerializer;
import org.apache.kafka.common.serialization.Serializer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.ConcurrentKafkaListenerContainerFactory;
import org.springframework.kafka.core.ConsumerFactory;
import org.springframework.kafka.core.DefaultKafkaProducerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.ContainerProperties;
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.kafka.support.serializer.DelegatingByTypeSerializer;
import org.springframework.kafka.support.serializer.JsonSerializer;
import org.springframework.util.backoff.FixedBackOff;

/**
 * Kafka configuration setting up listener container factories, Dead Letter Topic routing, and
 * manual acknowledgment for the matching engine command stream.
 */
@Configuration
public class KafkaConfig {

    @Bean
    public ConcurrentKafkaListenerContainerFactory<String, OrderCommand>
            orderCommandKafkaListenerContainerFactory(
                    ConsumerFactory<String, OrderCommand> consumerFactory,
                    KafkaTemplate<String, Object> kafkaTemplate,
                    ObjectMapper objectMapper) {
        ConcurrentKafkaListenerContainerFactory<String, OrderCommand> factory =
                new ConcurrentKafkaListenerContainerFactory<>();
        factory.setConsumerFactory(consumerFactory);
        factory.getContainerProperties().setAckMode(ContainerProperties.AckMode.MANUAL_IMMEDIATE);
        factory.getContainerProperties().setIdleEventInterval(250L);

        KafkaTemplate<String, Object> dltTemplate =
                createDeadLetterTemplate(kafkaTemplate, objectMapper);
        DeadLetterPublishingRecoverer recoverer =
                new DeadLetterPublishingRecoverer(
                        dltTemplate,
                        (record, ex) ->
                                new TopicPartition(record.topic() + ".DLT", record.partition()));

        DefaultErrorHandler errorHandler =
                new DefaultErrorHandler(recoverer, new FixedBackOff(0L, 0L));
        factory.setCommonErrorHandler(errorHandler);

        return factory;
    }

    private static KafkaTemplate<String, Object> createDeadLetterTemplate(
            KafkaTemplate<String, Object> primaryTemplate, ObjectMapper objectMapper) {
        Map<Class<?>, Serializer<?>> delegates = new LinkedHashMap<>();
        delegates.put(byte[].class, new ByteArraySerializer());
        delegates.put(Object.class, new JsonSerializer<>(objectMapper));
        DelegatingByTypeSerializer valueSerializer =
                new DelegatingByTypeSerializer(delegates, true);
        DefaultKafkaProducerFactory<String, Object> dltProducerFactory =
                new DefaultKafkaProducerFactory<>(
                        primaryTemplate.getProducerFactory().getConfigurationProperties(),
                        new StringSerializer(),
                        valueSerializer);
        return new KafkaTemplate<>(dltProducerFactory);
    }
}
