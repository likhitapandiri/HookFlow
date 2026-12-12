package com.hookflow.messaging.config;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;

class HookflowKafkaPropertiesTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withUserConfiguration(MessagingConfiguration.class)
            .withPropertyValues(
                    "hookflow.kafka.enabled=true",
                    "hookflow.kafka.bootstrap-servers=localhost:9092",
                    "hookflow.kafka.consumer-group=hookflow-delivery-workers",
                    "hookflow.kafka.topics.delivery-ready=hookflow.delivery.ready",
                    "hookflow.kafka.delivery-ready-partitions=3",
                    "hookflow.kafka.delivery-ready-replication-factor=1",
                    "hookflow.kafka.max-poll-records=10",
                    "hookflow.kafka.max-poll-interval-ms=300000",
                    "hookflow.kafka.consumer-concurrency=3",
                    "hookflow.kafka.send-timeout-seconds=5",
                    "hookflow.kafka.consumer-retry-backoff-ms=1000",
                    "hookflow.kafka.consumer-max-retries=2",
                    "hookflow.kafka.message-key-strategy=DELIVERY_ID"
            );

    @Test
    void bindsKafkaTopologyAndConsumerGroupProperties() {
        contextRunner.run(context -> {
            assertThat(context).hasSingleBean(HookflowKafkaProperties.class);
            HookflowKafkaProperties props = context.getBean(HookflowKafkaProperties.class);

            assertThat(props.enabled()).isTrue();
            assertThat(props.bootstrapServers()).isEqualTo("localhost:9092");
            assertThat(props.consumerGroup()).isEqualTo("hookflow-delivery-workers");
            assertThat(props.topics().deliveryReady()).isEqualTo("hookflow.delivery.ready");
            assertThat(props.deliveryReadyPartitions()).isEqualTo(3);
            assertThat(props.deliveryReadyReplicationFactor()).isEqualTo((short) 1);
            assertThat(props.maxPollRecords()).isEqualTo(10);
            assertThat(props.maxPollIntervalMs()).isEqualTo(300000);
            assertThat(props.consumerConcurrency()).isEqualTo(3);
            assertThat(props.sendTimeoutSeconds()).isEqualTo(5);
            assertThat(props.consumerRetryBackoffMs()).isEqualTo(1000L);
            assertThat(props.consumerMaxRetries()).isEqualTo(2L);
            assertThat(props.messageKeyStrategy())
                    .isEqualTo(HookflowKafkaProperties.MessageKeyStrategy.DELIVERY_ID);
        });
    }
}
