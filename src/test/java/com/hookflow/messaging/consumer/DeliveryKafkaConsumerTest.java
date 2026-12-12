package com.hookflow.messaging.consumer;

import com.hookflow.delivery.dto.ClaimedDelivery;
import com.hookflow.delivery.service.DeliveryClaimService;
import com.hookflow.delivery.worker.DeliveryWorker;
import com.hookflow.messaging.dto.DeliveryReadyMessage;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.kafka.support.Acknowledgment;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class DeliveryKafkaConsumerTest {

    @Mock
    private DeliveryClaimService deliveryClaimService;
    @Mock
    private DeliveryWorker deliveryWorker;
    @Mock
    private Acknowledgment acknowledgment;

    private DeliveryKafkaConsumer consumer;
    private final ObjectMapper objectMapper = new ObjectMapper();

    @BeforeEach
    void setUp() {
        consumer = new DeliveryKafkaConsumer(deliveryClaimService, deliveryWorker);
    }

    private ClaimedDelivery sampleClaimed(UUID deliveryId) {
        return new ClaimedDelivery(
                deliveryId,
                UUID.randomUUID(),
                "payment.success",
                objectMapper.createObjectNode().put("id", "PAY-1"),
                Instant.now(),
                UUID.randomUUID(),
                "https://example.com/hook",
                5000
        );
    }

    @Test
    void claimsFromPostgresProcessesDeliveryAndAcknowledgesOffset() {
        UUID deliveryId = UUID.randomUUID();
        ClaimedDelivery claimed = sampleClaimed(deliveryId);
        DeliveryReadyMessage message = new DeliveryReadyMessage(
                UUID.randomUUID(),
                deliveryId,
                claimed.eventId(),
                UUID.randomUUID(),
                "payment.success"
        );

        when(deliveryClaimService.claimPendingDeliveryById(deliveryId))
                .thenReturn(Optional.of(claimed));
        when(deliveryWorker.processDelivery(claimed)).thenReturn(true);

        consumer.consume(message, acknowledgment);

        verify(deliveryWorker).processDelivery(claimed);
        verify(acknowledgment).acknowledge();
    }

    @Test
    void skipsDuplicateMessageWhenPostgresClaimReturnsEmptyAndAcknowledges() {
        UUID deliveryId = UUID.randomUUID();
        DeliveryReadyMessage message = new DeliveryReadyMessage(
                UUID.randomUUID(),
                deliveryId,
                UUID.randomUUID(),
                UUID.randomUUID(),
                "payment.success"
        );

        when(deliveryClaimService.claimPendingDeliveryById(deliveryId))
                .thenReturn(Optional.empty());

        consumer.consume(message, acknowledgment);

        verify(deliveryWorker, never()).processDelivery(any());
        verify(acknowledgment).acknowledge();
    }

    @Test
    void ignoresNullDeliveryIdWithoutCrashingConsumer() {
        DeliveryReadyMessage invalid = new DeliveryReadyMessage(
                UUID.randomUUID(),
                null,
                UUID.randomUUID(),
                UUID.randomUUID(),
                "payment.success"
        );

        consumer.consume(invalid, acknowledgment);

        verify(deliveryClaimService, never()).claimPendingDeliveryById(any());
        verify(acknowledgment).acknowledge();
    }

    @Test
    void doesNotAcknowledgeOffsetWhenExecutionInterrupted() {
        UUID deliveryId = UUID.randomUUID();
        ClaimedDelivery claimed = sampleClaimed(deliveryId);
        DeliveryReadyMessage message = new DeliveryReadyMessage(
                UUID.randomUUID(),
                deliveryId,
                claimed.eventId(),
                UUID.randomUUID(),
                "payment.success"
        );

        when(deliveryClaimService.claimPendingDeliveryById(deliveryId))
                .thenReturn(Optional.of(claimed));
        when(deliveryWorker.processDelivery(claimed)).thenReturn(false);

        assertThatThrownBy(() -> consumer.consume(message, acknowledgment))
                .isInstanceOf(IllegalStateException.class);

        verify(acknowledgment, never()).acknowledge();
    }
}
