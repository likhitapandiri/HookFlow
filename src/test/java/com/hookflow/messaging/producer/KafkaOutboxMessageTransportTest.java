package com.hookflow.messaging.producer;

import com.hookflow.messaging.config.HookflowKafkaProperties;
import com.hookflow.messaging.dto.DeliveryReadyMessage;
import com.hookflow.outbox.dto.ClaimedOutboxEvent;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.clients.producer.RecordMetadata;
import org.apache.kafka.common.TopicPartition;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.SendResult;
import tools.jackson.databind.ObjectMapper;

import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class KafkaOutboxMessageTransportTest {

    @Mock
    private KafkaTemplate<String, DeliveryReadyMessage> kafkaTemplate;

    private final ObjectMapper objectMapper = new ObjectMapper();

    private HookflowKafkaProperties props(HookflowKafkaProperties.MessageKeyStrategy strategy) {
        return new HookflowKafkaProperties(
                true,
                "localhost:9092",
                "hookflow-delivery-workers",
                new HookflowKafkaProperties.Topics("hookflow.delivery.ready"),
                3,
                (short) 1,
                10,
                300000,
                3,
                5,
                1000L,
                2L,
                strategy
        );
    }

    private ClaimedOutboxEvent sampleOutbox(UUID outboxId, UUID deliveryId, UUID eventId, UUID tenantId) {
        var payload = objectMapper.createObjectNode()
                .put("messageId", outboxId.toString())
                .put("deliveryId", deliveryId.toString())
                .put("eventId", eventId.toString())
                .put("tenantId", tenantId.toString())
                .put("eventType", "payment.success");

        return new ClaimedOutboxEvent(
                outboxId,
                deliveryId,
                "delivery.ready",
                payload,
                UUID.randomUUID(),
                1
        );
    }

    @Test
    void publishesDeliveryReadyMessageWithDeliveryIdKeyAndWaitsForAck() {
        UUID outboxId = UUID.randomUUID();
        UUID deliveryId = UUID.randomUUID();
        UUID eventId = UUID.randomUUID();
        UUID tenantId = UUID.randomUUID();

        var transport = new KafkaOutboxMessageTransport(
                kafkaTemplate,
                props(HookflowKafkaProperties.MessageKeyStrategy.DELIVERY_ID)
        );

        SendResult<String, DeliveryReadyMessage> sendResult = new SendResult<>(
                new ProducerRecord<>("hookflow.delivery.ready", deliveryId.toString(), null),
                new RecordMetadata(new TopicPartition("hookflow.delivery.ready", 1), 0L, 42, 0L, 0, 0)
        );

        when(kafkaTemplate.send(eq("hookflow.delivery.ready"), eq(deliveryId.toString()), any()))
                .thenReturn(CompletableFuture.completedFuture(sendResult));

        transport.publish(sampleOutbox(outboxId, deliveryId, eventId, tenantId));

        ArgumentCaptor<DeliveryReadyMessage> messageCaptor =
                ArgumentCaptor.forClass(DeliveryReadyMessage.class);
        verify(kafkaTemplate).send(
                eq("hookflow.delivery.ready"),
                eq(deliveryId.toString()),
                messageCaptor.capture()
        );

        DeliveryReadyMessage sent = messageCaptor.getValue();
        assertThat(sent.messageId()).isEqualTo(outboxId);
        assertThat(sent.deliveryId()).isEqualTo(deliveryId);
        assertThat(sent.eventId()).isEqualTo(eventId);
        assertThat(sent.tenantId()).isEqualTo(tenantId);
        assertThat(sent.eventType()).isEqualTo("payment.success");
    }

    @Test
    void wrapsBrokerFailureSoOutboxCanRetry() {
        UUID deliveryId = UUID.randomUUID();
        var transport = new KafkaOutboxMessageTransport(
                kafkaTemplate,
                props(HookflowKafkaProperties.MessageKeyStrategy.DELIVERY_ID)
        );

        CompletableFuture<SendResult<String, DeliveryReadyMessage>> failedFuture =
                CompletableFuture.failedFuture(new RuntimeException("Broker unavailable"));

        when(kafkaTemplate.send(eq("hookflow.delivery.ready"), eq(deliveryId.toString()), any()))
                .thenReturn(failedFuture);

        ClaimedOutboxEvent outbox = sampleOutbox(
                UUID.randomUUID(),
                deliveryId,
                UUID.randomUUID(),
                UUID.randomUUID()
        );

        assertThatThrownBy(() -> transport.publish(outbox))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Broker unavailable");
    }
}
