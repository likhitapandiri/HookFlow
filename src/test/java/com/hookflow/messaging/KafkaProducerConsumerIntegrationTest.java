package com.hookflow.messaging;

import com.hookflow.delivery.dto.ClaimedDelivery;
import com.hookflow.delivery.service.DeliveryClaimService;
import com.hookflow.delivery.worker.DeliveryWorker;
import com.hookflow.messaging.config.HookflowKafkaProperties;
import com.hookflow.messaging.config.KafkaConfiguration;
import com.hookflow.messaging.config.MessagingConfiguration;
import com.hookflow.messaging.consumer.DeliveryKafkaConsumer;
import com.hookflow.messaging.consumer.ProcessedMessageService;
import com.hookflow.messaging.dto.DeliveryReadyMessage;
import com.hookflow.messaging.producer.KafkaOutboxMessageTransport;
import com.hookflow.outbox.dto.ClaimedOutboxEvent;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.test.context.EmbeddedKafka;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import tools.jackson.databind.ObjectMapper;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@SpringBootTest(
        classes = {
                MessagingConfiguration.class,
                KafkaConfiguration.class,
                KafkaOutboxMessageTransport.class,
                DeliveryKafkaConsumer.class
        },
        properties = {
                "hookflow.kafka.enabled=true",
                "hookflow.kafka.bootstrap-servers=${spring.embedded.kafka.brokers}",
                "hookflow.kafka.consumer-group=hookflow-delivery-workers-test",
                "hookflow.kafka.topics.delivery-ready=hookflow.delivery.ready",
                "hookflow.kafka.delivery-ready-partitions=3",
                "hookflow.kafka.delivery-ready-replication-factor=1",
                "hookflow.kafka.max-poll-records=10",
                "hookflow.kafka.max-poll-interval-ms=300000",
                "hookflow.kafka.consumer-concurrency=1",
                "hookflow.kafka.send-timeout-seconds=5",
                "hookflow.kafka.consumer-retry-backoff-ms=100",
                "hookflow.kafka.consumer-max-retries=1",
                "hookflow.kafka.message-key-strategy=DELIVERY_ID"
        }
)
@EmbeddedKafka(
        partitions = 3,
        topics = {"hookflow.delivery.ready"}
)
@DirtiesContext
class KafkaProducerConsumerIntegrationTest {

    @Autowired
    private KafkaOutboxMessageTransport producerTransport;

    @Autowired
    private KafkaTemplate<String, DeliveryReadyMessage> deliveryKafkaTemplate;

    @Autowired
    private HookflowKafkaProperties kafkaProperties;

    @MockitoBean
    private DeliveryClaimService deliveryClaimService;

    @MockitoBean
    private DeliveryWorker deliveryWorker;

    @MockitoBean
    private ProcessedMessageService processedMessageService;

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    void producesOutboxMessageToKafkaAndConsumesThroughConsumerGroup() throws Exception {
        UUID outboxId = UUID.randomUUID();
        UUID deliveryId = UUID.randomUUID();
        UUID eventId = UUID.randomUUID();
        UUID tenantId = UUID.randomUUID();

        ClaimedDelivery claimedDelivery = new ClaimedDelivery(
                deliveryId,
                eventId,
                "payment.success",
                objectMapper.createObjectNode().put("amount", 1500),
                Instant.now(),
                UUID.randomUUID(),
                "https://example.com/hook",
                5000
        );

        CountDownLatch processedLatch = new CountDownLatch(1);
        when(deliveryClaimService.claimPendingDeliveryById(deliveryId))
                .thenReturn(Optional.of(claimedDelivery))
                .thenReturn(Optional.empty());
        when(deliveryWorker.processDelivery(claimedDelivery)).thenAnswer(inv -> {
            processedLatch.countDown();
            return true;
        });

        var payload = objectMapper.createObjectNode()
                .put("messageId", outboxId.toString())
                .put("deliveryId", deliveryId.toString())
                .put("eventId", eventId.toString())
                .put("tenantId", tenantId.toString())
                .put("eventType", "payment.success");

        ClaimedOutboxEvent outboxEvent = new ClaimedOutboxEvent(
                outboxId,
                deliveryId,
                "delivery.ready",
                payload,
                UUID.randomUUID(),
                1
        );

        // Publish twice to verify duplicate Kafka message safety:
        // 1st message processes and marks messageId processed; 2nd is skipped before DB claim
        when(processedMessageService.isAlreadyProcessed(outboxId))
                .thenReturn(false)
                .thenReturn(true);
        producerTransport.publish(outboxEvent);
        producerTransport.publish(outboxEvent);

        assertThat(processedLatch.await(10, TimeUnit.SECONDS)).isTrue();
        verify(processedMessageService, timeout(5000).times(1))
                .markProcessed(any(), any(), any(), any(), any(), any());
        verify(deliveryClaimService, timeout(5000).times(1)).claimPendingDeliveryById(deliveryId);
        verify(deliveryWorker, timeout(5000).times(1)).processDelivery(any());
    }
}
