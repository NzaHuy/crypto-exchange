package com.cryptoexchange.trading.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.cryptoexchange.common.command.OrderCommand;
import com.cryptoexchange.trading.kafka.OrderCommandConsumer;
import java.time.Duration;
import java.util.List;
import java.util.Objects;
import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.common.TopicPartition;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.kafka.config.ConcurrentKafkaListenerContainerFactory;
import org.springframework.kafka.core.ConsumerFactory;
import org.springframework.kafka.listener.ConcurrentMessageListenerContainer;
import org.springframework.kafka.listener.ConsumerAwareRebalanceListener;
import org.springframework.kafka.listener.ContainerProperties;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.kafka.listener.MessageListenerContainer;
import org.springframework.kafka.support.serializer.DeserializationException;

@SuppressWarnings("unchecked")
class KafkaConfigTest {

    @Test
    @DisplayName("configures concurrency, manual immediate ack, and strict blocking error handler")
    void configuresFactoryWithStrictBlockingErrorHandler() {
        KafkaConfig config = new KafkaConfig();
        ConsumerFactory<String, OrderCommand> consumerFactory = mock(ConsumerFactory.class);
        OrderCommandConsumer orderCommandConsumer = mock(OrderCommandConsumer.class);
        ObjectProvider<OrderCommandConsumer> consumerProvider = mock(ObjectProvider.class);
        when(consumerProvider.getObject()).thenReturn(orderCommandConsumer);

        ConcurrentKafkaListenerContainerFactory<String, OrderCommand> factory =
                config.orderCommandKafkaListenerContainerFactory(
                        consumerFactory,
                        consumerProvider,
                        6,
                        Duration.ofMillis(1),
                        Duration.ofMillis(5));

        ConcurrentMessageListenerContainer<String, OrderCommand> container =
                factory.createContainer("trading.order-commands");

        assertThat(container.getConcurrency()).isEqualTo(6);
        assertThat(factory.getContainerProperties().getAckMode())
                .isEqualTo(ContainerProperties.AckMode.MANUAL_IMMEDIATE);
        assertThat(factory.getContainerProperties().getIdleEventInterval()).isEqualTo(250L);
        assertThat(factory.getContainerProperties().isObservationEnabled()).isTrue();
        assertThat(factory.getContainerProperties().getConsumerRebalanceListener())
                .isInstanceOf(ConsumerAwareRebalanceListener.class);
        ConsumerAwareRebalanceListener rebalanceListener =
                (ConsumerAwareRebalanceListener)
                        Objects.requireNonNull(
                                factory.getContainerProperties().getConsumerRebalanceListener());
        Consumer<?, ?> rebalanceConsumer = mock(Consumer.class);
        List<TopicPartition> rebalancePartitions =
                List.of(new TopicPartition("trading.order-commands", 0));
        rebalanceListener.onPartitionsAssigned(rebalanceConsumer, rebalancePartitions);
        rebalanceListener.onPartitionsRevokedAfterCommit(rebalanceConsumer, rebalancePartitions);
        rebalanceListener.onPartitionsLost(rebalanceConsumer, rebalancePartitions);
        verify(orderCommandConsumer).onPartitionsAssigned(rebalanceConsumer, rebalancePartitions);
        verify(orderCommandConsumer)
                .onPartitionsRevokedAfterCommit(rebalanceConsumer, rebalancePartitions);
        verify(orderCommandConsumer).onPartitionsLost(rebalanceConsumer, rebalancePartitions);
        assertThat(container.getCommonErrorHandler()).isInstanceOf(DefaultErrorHandler.class);

        DefaultErrorHandler errorHandler = (DefaultErrorHandler) container.getCommonErrorHandler();
        ConsumerRecord<?, ?> failedRecord =
                new ConsumerRecord<>("trading.order-commands", 0, 42L, "BTC_USDT", null);
        Consumer<?, ?> consumer = mock(Consumer.class);
        MessageListenerContainer listenerContainer = mock(MessageListenerContainer.class);

        // Even DeserializationException must seek back (block) and never skip the offset
        DeserializationException deserEx =
                new DeserializationException("corrupt", new byte[0], false, new RuntimeException());
        assertThatThrownBy(
                        () ->
                                errorHandler.handleRemaining(
                                        deserEx,
                                        List.of(failedRecord),
                                        consumer,
                                        listenerContainer))
                .isInstanceOf(RuntimeException.class);
        verify(consumer).seek(new TopicPartition("trading.order-commands", 0), 42L);
    }

    @Test
    @DisplayName("rejects non-positive concurrency")
    void rejectsNonPositiveConcurrency() {
        KafkaConfig config = new KafkaConfig();
        ConsumerFactory<String, OrderCommand> consumerFactory = mock(ConsumerFactory.class);
        ObjectProvider<OrderCommandConsumer> consumerProvider = mock(ObjectProvider.class);

        assertThatThrownBy(
                        () ->
                                config.orderCommandKafkaListenerContainerFactory(
                                        consumerFactory,
                                        consumerProvider,
                                        0,
                                        Duration.ofMillis(100),
                                        Duration.ofSeconds(5)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("concurrency must be >= 1");
    }
}
