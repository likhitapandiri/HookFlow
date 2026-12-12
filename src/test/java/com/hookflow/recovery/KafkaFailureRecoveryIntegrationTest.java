package com.hookflow.recovery;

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
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.common.serialization.StringSerializer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.kafka.core.DefaultKafkaProducerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.test.context.EmbeddedKafka;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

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
                "hookflow.kafka.consumer-group=hookflow-recovery-test",
                "hookflow.kafka.topics.delivery-ready=hookflow.delivery.ready.recovery",
                "hookflow.kafka.delivery-ready-partitions=3",
                "hookflow.kafka.delivery-ready-replication-factor=1",
                "hookflow.kafka.max-poll-records=10",
                "hookflow.kafka.max-poll-interval-ms=300000",
                "hookflow.kafka.consumer-concurrency=1",
                "hookflow.kafka.send-timeout-seconds=5",
                "hookflow.kafka.consumer-retry-backoff-ms=50",
                "hookflow.kafka.consumer-max-retries=2",
                "hookflow.kafka.message-key-strategy=DELIVERY_ID"
        }
)
@EmbeddedKafka(
        partitions = 3,
        topics = {"hookflow.delivery.ready.recovery"}
)
@DirtiesContext
class KafkaFailureRecoveryIntegrationTest {

    @Autowired
    private KafkaOutboxMessageTransport producerTransport;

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
    void retriesUncommittedRecordOnConsumerFailureAndSkipsPoisonPill() throws Exception {
        UUID deliveryIdRetry = UUID.randomUUID();
        UUID deliveryIdAfterPoison = UUID.randomUUID();

        ClaimedDelivery retryClaimed = sampleClaimed(deliveryIdRetry);
        ClaimedDelivery afterPoisonClaimed = sampleClaimed(deliveryIdAfterPoison);

        AtomicInteger retryCalls = new AtomicInteger();
        CountDownLatch retrySucceededLatch = new CountDownLatch(1);
        CountDownLatch afterPoisonLatch = new CountDownLatch(1);

        when(deliveryClaimService.claimPendingDeliveryById(deliveryIdRetry))
                .thenReturn(Optional.of(retryClaimed));
        when(deliveryClaimService.claimPendingDeliveryById(deliveryIdAfterPoison))
                .thenReturn(Optional.of(afterPoisonClaimed));

        // Simulate consumer failure on 1st attempt (before ack), succeeding on retry
        when(deliveryWorker.processDelivery(retryClaimed)).thenAnswer(inv -> {
            if (retryCalls.incrementAndGet() == 1) {
                throw new IllegalStateException("Simulated transient consumer failure");
            }
            retrySucceededLatch.countDown();
            return true;
        });

        when(deliveryWorker.processDelivery(afterPoisonClaimed)).thenAnswer(inv -> {
            afterPoisonLatch.countDown();
            return true;
        });

        // 1. Publish delivery that fails once in consumer before ack, then recovers
        producerTransport.publish(outboxFor(deliveryIdRetry));
        assertThat(retrySucceededLatch.await(10, TimeUnit.SECONDS)).isTrue();
        assertThat(retryCalls.get()).isEqualTo(2);

        // 2. Publish malformed poison-pill JSON directly to topic, then valid delivery
        var rawFactory = new DefaultKafkaProducerFactory<String, String>(Map.of(
                ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, kafkaProperties.bootstrapServers(),
                ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, StringSerializer.class,
                ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, StringSerializer.class
        ));
        var rawTemplate = new KafkaTemplate<>(rawFactory);
        rawTemplate.send(kafkaProperties.topics().deliveryReady(), deliveryIdAfterPoison.toString(), "{not-valid-json")
                .get(5, TimeUnit.SECONDS);
        rawFactory.destroy();

        producerTransport.publish(outboxFor(deliveryIdAfterPoison));
        assertThat(afterPoisonLatch.await(10, TimeUnit.SECONDS)).isTrue();

        verify(deliveryWorker, timeout(5000).times(1)).processDelivery(afterPoisonClaimed);
        verify(deliveryWorker, timeout(5000).times(3)).processDelivery(any());
    }

    private ClaimedOutboxEvent outboxFor(UUID deliveryId) {
        UUID outboxId = UUID.randomUUID();
        var payload = objectMapper.createObjectNode()
                .put("messageId", outboxId.toString())
                .put("deliveryId", deliveryId.toString())
                .put("eventId", UUID.randomUUID().toString())
                .put("tenantId", UUID.randomUUID().toString())
                .put("eventType", "payment.success");
        return new ClaimedOutboxEvent(outboxId, deliveryId, "delivery.ready", payload, UUID.randomUUID(), 1);
    }

    private ClaimedDelivery sampleClaimed(UUID deliveryId) {
        return new ClaimedDelivery(
                deliveryId,
                UUID.randomUUID(),
                "payment.success",
                objectMapper.createObjectNode().put("amount", 1500),
                Instant.now(),
                UUID.randomUUID(),
                "https://example.com/hook",
                5000,
                UUID.randomUUID()
        );
    }
}
