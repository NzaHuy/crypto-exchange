package com.cryptoexchange.trading.config;

import com.cryptoexchange.common.command.OrderCommand;
import com.cryptoexchange.trading.kafka.OrderCommandConsumer;
import java.time.Duration;
import java.util.Collection;
import java.util.Map;
import java.util.Objects;
import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.common.TopicPartition;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.ConcurrentKafkaListenerContainerFactory;
import org.springframework.kafka.core.ConsumerFactory;
import org.springframework.kafka.listener.ConsumerAwareRebalanceListener;
import org.springframework.kafka.listener.ContainerProperties;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.util.backoff.ExponentialBackOff;

/**
 * Kafka configuration for the matching engine command stream.
 *
 * <p>Configures one consumer thread per partition for strict per-symbol ordering, manual immediate
 * acknowledgment, and a strict blocking error handler with capped exponential backoff (no dead
 * letter topic skipping) so processing or serialization failures never violate price-time priority.
 */
@Configuration
public class KafkaConfig {

    private static final long DEFAULT_IDLE_EVENT_INTERVAL_MS = 250L;
    private static final double BACKOFF_MULTIPLIER = 2.0;

    @Bean
    public ConcurrentKafkaListenerContainerFactory<String, OrderCommand>
            orderCommandKafkaListenerContainerFactory(
                    ConsumerFactory<String, OrderCommand> consumerFactory,
                    ObjectProvider<OrderCommandConsumer> orderCommandConsumerProvider,
                    @Value("${trading.kafka.consumer.concurrency:6}") int concurrency,
                    @Value("${trading.kafka.consumer.retry-initial-interval:100ms}")
                            Duration retryInitialInterval,
                    @Value("${trading.kafka.consumer.retry-max-interval:5s}")
                            Duration retryMaxInterval) {
        Objects.requireNonNull(
                orderCommandConsumerProvider, "orderCommandConsumerProvider must not be null");
        if (concurrency < 1) {
            throw new IllegalArgumentException("concurrency must be >= 1, got: " + concurrency);
        }
        long initialMs = Math.max(1L, retryInitialInterval.toMillis());
        long maxMs = Math.max(initialMs, retryMaxInterval.toMillis());

        ConcurrentKafkaListenerContainerFactory<String, OrderCommand> factory =
                new ConcurrentKafkaListenerContainerFactory<>();
        factory.setConsumerFactory(consumerFactory);
        factory.setConcurrency(concurrency);
        factory.getContainerProperties().setAckMode(ContainerProperties.AckMode.MANUAL_IMMEDIATE);
        factory.getContainerProperties().setIdleEventInterval(DEFAULT_IDLE_EVENT_INTERVAL_MS);
        factory.getContainerProperties().setObservationEnabled(true);
        factory.getContainerProperties()
                .setConsumerRebalanceListener(
                        new ConsumerAwareRebalanceListener() {
                            @Override
                            public void onPartitionsAssigned(
                                    Consumer<?, ?> consumer,
                                    Collection<TopicPartition> partitions) {
                                orderCommandConsumerProvider
                                        .getObject()
                                        .onPartitionsAssigned(consumer, partitions);
                            }

                            @Override
                            public void onPartitionsRevokedAfterCommit(
                                    Consumer<?, ?> consumer,
                                    Collection<TopicPartition> partitions) {
                                orderCommandConsumerProvider
                                        .getObject()
                                        .onPartitionsRevokedAfterCommit(consumer, partitions);
                            }

                            @Override
                            public void onPartitionsLost(
                                    Consumer<?, ?> consumer,
                                    Collection<TopicPartition> partitions) {
                                orderCommandConsumerProvider
                                        .getObject()
                                        .onPartitionsLost(consumer, partitions);
                            }
                        });

        ExponentialBackOff backOff = new ExponentialBackOff(initialMs, BACKOFF_MULTIPLIER);
        backOff.setMaxInterval(maxMs);

        DefaultErrorHandler errorHandler = new DefaultErrorHandler(backOff);
        // Treat every exception (including deserialization failures) as retryable so a partition
        // blocks indefinitely rather than skipping records and corrupting price-time priority.
        errorHandler.setClassifications(Map.of(), true);
        errorHandler.setCommitRecovered(false);
        factory.setCommonErrorHandler(errorHandler);

        return factory;
    }
}
