package com.hookflow.messaging.config;

import com.hookflow.messaging.dto.DeliveryReadyMessage;
import lombok.extern.slf4j.Slf4j;
import org.apache.kafka.clients.admin.AdminClientConfig;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.annotation.EnableKafka;
import org.springframework.kafka.config.ConcurrentKafkaListenerContainerFactory;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.core.ConsumerFactory;
import org.springframework.kafka.core.DefaultKafkaConsumerFactory;
import org.springframework.kafka.core.DefaultKafkaProducerFactory;
import org.springframework.kafka.core.KafkaAdmin;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.core.ProducerFactory;
import org.springframework.kafka.listener.ContainerProperties;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.kafka.support.serializer.DeserializationException;
import org.springframework.kafka.support.serializer.ErrorHandlingDeserializer;
import org.springframework.kafka.support.serializer.JacksonJsonDeserializer;
import org.springframework.kafka.support.serializer.JacksonJsonSerializer;
import org.springframework.util.backoff.FixedBackOff;

import java.util.HashMap;
import java.util.Map;

@Slf4j
@EnableKafka
@Configuration
@ConditionalOnProperty(name = "hookflow.kafka.enabled", havingValue = "true", matchIfMissing = true)
public class KafkaConfiguration {

    @Bean
    public KafkaAdmin kafkaAdmin(HookflowKafkaProperties properties) {
        Map<String, Object> configs = new HashMap<>();
        configs.put(AdminClientConfig.BOOTSTRAP_SERVERS_CONFIG, properties.bootstrapServers());
        KafkaAdmin admin = new KafkaAdmin(configs);
        admin.setFatalIfBrokerNotAvailable(false);
        return admin;
    }

    @Bean
    public NewTopic deliveryReadyTopic(HookflowKafkaProperties properties) {
        return TopicBuilder.name(properties.topics().deliveryReady())
                .partitions(properties.deliveryReadyPartitions())
                .replicas(properties.deliveryReadyReplicationFactor())
                .build();
    }

    @Bean
    public ProducerFactory<String, DeliveryReadyMessage> deliveryProducerFactory(
            HookflowKafkaProperties properties
    ) {
        Map<String, Object> config = new HashMap<>();
        config.put(ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, properties.bootstrapServers());
        config.put(ProducerConfig.ACKS_CONFIG, "all");
        config.put(ProducerConfig.ENABLE_IDEMPOTENCE_CONFIG, true);
        config.put(ProducerConfig.RETRIES_CONFIG, 3);
        config.put(ProducerConfig.REQUEST_TIMEOUT_MS_CONFIG, 5000);
        config.put(ProducerConfig.DELIVERY_TIMEOUT_MS_CONFIG, 15000);

        JacksonJsonSerializer<DeliveryReadyMessage> valueSerializer =
                new JacksonJsonSerializer<DeliveryReadyMessage>().noTypeInfo();

        return new DefaultKafkaProducerFactory<>(
                config,
                new StringSerializer(),
                valueSerializer
        );
    }

    @Bean
    public KafkaTemplate<String, DeliveryReadyMessage> deliveryKafkaTemplate(
            ProducerFactory<String, DeliveryReadyMessage> deliveryProducerFactory
    ) {
        return new KafkaTemplate<>(deliveryProducerFactory);
    }

    @Bean
    public ConsumerFactory<String, DeliveryReadyMessage> deliveryConsumerFactory(
            HookflowKafkaProperties properties
    ) {
        Map<String, Object> config = new HashMap<>();
        config.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, properties.bootstrapServers());
        config.put(ConsumerConfig.GROUP_ID_CONFIG, properties.consumerGroup());
        config.put(ConsumerConfig.ENABLE_AUTO_COMMIT_CONFIG, false);
        config.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
        config.put(ConsumerConfig.MAX_POLL_RECORDS_CONFIG, properties.maxPollRecords());
        config.put(ConsumerConfig.MAX_POLL_INTERVAL_MS_CONFIG, properties.maxPollIntervalMs());

        JacksonJsonDeserializer<DeliveryReadyMessage> jsonDeserializer =
                new JacksonJsonDeserializer<>(DeliveryReadyMessage.class, false)
                        .ignoreTypeHeaders()
                        .trustedPackages("com.hookflow.messaging.dto");

        ErrorHandlingDeserializer<String> keyDeserializer =
                new ErrorHandlingDeserializer<>(new StringDeserializer());
        ErrorHandlingDeserializer<DeliveryReadyMessage> valueDeserializer =
                new ErrorHandlingDeserializer<>(jsonDeserializer);

        return new DefaultKafkaConsumerFactory<>(config, keyDeserializer, valueDeserializer);
    }

    @Bean
    public DefaultErrorHandler deliveryKafkaErrorHandler(HookflowKafkaProperties properties) {
        DefaultErrorHandler errorHandler = new DefaultErrorHandler(
                (record, exception) -> log.error(
                        "Kafka consumer exhausted retries for topic={}, partition={}, offset={}, key={}: {}",
                        record.topic(),
                        record.partition(),
                        record.offset(),
                        record.key(),
                        exception.getMessage(),
                        exception
                ),
                new FixedBackOff(
                        properties.consumerRetryBackoffMs(),
                        properties.consumerMaxRetries()
                )
        );
        errorHandler.addNotRetryableExceptions(
                IllegalArgumentException.class,
                DeserializationException.class
        );
        return errorHandler;
    }

    @Bean
    public ConcurrentKafkaListenerContainerFactory<String, DeliveryReadyMessage>
    deliveryKafkaListenerContainerFactory(
            ConsumerFactory<String, DeliveryReadyMessage> deliveryConsumerFactory,
            DefaultErrorHandler deliveryKafkaErrorHandler,
            HookflowKafkaProperties properties
    ) {
        ConcurrentKafkaListenerContainerFactory<String, DeliveryReadyMessage> factory =
                new ConcurrentKafkaListenerContainerFactory<>();
        factory.setConsumerFactory(deliveryConsumerFactory);
        factory.setConcurrency(properties.consumerConcurrency());
        factory.setCommonErrorHandler(deliveryKafkaErrorHandler);
        factory.getContainerProperties().setAckMode(ContainerProperties.AckMode.MANUAL_IMMEDIATE);
        factory.setMissingTopicsFatal(false);
        return factory;
    }
}
