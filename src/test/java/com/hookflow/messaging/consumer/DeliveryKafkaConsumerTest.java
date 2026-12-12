package com.hookflow.messaging.consumer;

import com.hookflow.delivery.dto.ClaimedDelivery;
import com.hookflow.delivery.service.DeliveryClaimService;
import com.hookflow.delivery.worker.DeliveryWorker;
import com.hookflow.messaging.config.HookflowKafkaProperties;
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
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class DeliveryKafkaConsumerTest {

    @Mock
    private DeliveryClaimService deliveryClaimService;
    @Mock
    private DeliveryWorker deliveryWorker;
    @Mock
    private ProcessedMessageService processedMessageService;
    @Mock
    private Acknowledgment acknowledgment;

    private DeliveryKafkaConsumer consumer;
    private final ObjectMapper objectMapper = new ObjectMapper();
    private final HookflowKafkaProperties kafkaProperties = new HookflowKafkaProperties(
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
            HookflowKafkaProperties.MessageKeyStrategy.DELIVERY_ID
    );

    @BeforeEach
    void setUp() {
        consumer = new DeliveryKafkaConsumer(
                deliveryClaimService,
                deliveryWorker,
                processedMessageService,
                kafkaProperties
        );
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
                5000,
                UUID.randomUUID()
        );
    }

    @Test
    void claimsFromPostgresProcessesDeliveryMarksProcessedAndAcknowledgesOffset() {
        UUID messageId = UUID.randomUUID();
        UUID deliveryId = UUID.randomUUID();
        ClaimedDelivery claimed = sampleClaimed(deliveryId);
        DeliveryReadyMessage message = new DeliveryReadyMessage(
                messageId,
                deliveryId,
                claimed.eventId(),
                UUID.randomUUID(),
                "payment.success"
        );

        when(processedMessageService.isAlreadyProcessed(messageId)).thenReturn(false);
        when(deliveryClaimService.claimPendingDeliveryById(deliveryId))
                .thenReturn(Optional.of(claimed));
        when(deliveryWorker.processDelivery(claimed)).thenReturn(true);

        consumer.consume(message, "hookflow.delivery.ready", 1, 15L, acknowledgment);

        verify(deliveryWorker).processDelivery(claimed);
        verify(processedMessageService).markProcessed(
                messageId,
                deliveryId,
                "hookflow-delivery-workers",
                "hookflow.delivery.ready",
                1,
                15L
        );
        verify(acknowledgment).acknowledge();
    }

    @Test
    void skipsRedeliveredMessageWhenAlreadyMarkedProcessed() {
        UUID messageId = UUID.randomUUID();
        UUID deliveryId = UUID.randomUUID();
        DeliveryReadyMessage message = new DeliveryReadyMessage(
                messageId,
                deliveryId,
                UUID.randomUUID(),
                UUID.randomUUID(),
                "payment.success"
        );

        when(processedMessageService.isAlreadyProcessed(messageId)).thenReturn(true);

        consumer.consume(message, "hookflow.delivery.ready", 0, 10L, acknowledgment);

        verifyNoInteractions(deliveryClaimService, deliveryWorker);
        verify(processedMessageService, never()).markProcessed(any(), any(), any(), any(), any(), any());
        verify(acknowledgment).acknowledge();
    }

    @Test
    void skipsDuplicateMessageWhenPostgresClaimReturnsEmptyAndAcknowledges() {
        UUID messageId = UUID.randomUUID();
        UUID deliveryId = UUID.randomUUID();
        DeliveryReadyMessage message = new DeliveryReadyMessage(
                messageId,
                deliveryId,
                UUID.randomUUID(),
                UUID.randomUUID(),
                "payment.success"
        );

        when(processedMessageService.isAlreadyProcessed(messageId)).thenReturn(false);
        when(deliveryClaimService.claimPendingDeliveryById(deliveryId))
                .thenReturn(Optional.empty());

        consumer.consume(message, "hookflow.delivery.ready", 0, 11L, acknowledgment);

        verify(deliveryWorker, never()).processDelivery(any());
        verify(processedMessageService, never()).markProcessed(any(), any(), any(), any(), any(), any());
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

        consumer.consume(invalid, "hookflow.delivery.ready", 0, 12L, acknowledgment);

        verifyNoInteractions(deliveryClaimService, deliveryWorker, processedMessageService);
        verify(acknowledgment).acknowledge();
    }

    @Test
    void doesNotMarkProcessedOrAcknowledgeOffsetWhenExecutionInterrupted() {
        UUID messageId = UUID.randomUUID();
        UUID deliveryId = UUID.randomUUID();
        ClaimedDelivery claimed = sampleClaimed(deliveryId);
        DeliveryReadyMessage message = new DeliveryReadyMessage(
                messageId,
                deliveryId,
                claimed.eventId(),
                UUID.randomUUID(),
                "payment.success"
        );

        when(processedMessageService.isAlreadyProcessed(messageId)).thenReturn(false);
        when(deliveryClaimService.claimPendingDeliveryById(deliveryId))
                .thenReturn(Optional.of(claimed));
        when(deliveryWorker.processDelivery(claimed)).thenReturn(false);

        assertThatThrownBy(() ->
                consumer.consume(message, "hookflow.delivery.ready", 0, 13L, acknowledgment)
        ).isInstanceOf(IllegalStateException.class);

        verify(processedMessageService, never()).markProcessed(any(), any(), any(), any(), any(), any());
        verify(acknowledgment, never()).acknowledge();
    }
}
