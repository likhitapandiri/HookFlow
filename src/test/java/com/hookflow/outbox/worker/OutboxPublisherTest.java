package com.hookflow.outbox.worker;

import com.hookflow.outbox.dto.ClaimedOutboxEvent;
import com.hookflow.outbox.service.OutboxClaimService;
import com.hookflow.outbox.service.OutboxMessageTransport;
import com.hookflow.outbox.service.OutboxResultService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import tools.jackson.databind.ObjectMapper;

import java.util.List;
import java.util.UUID;

import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class OutboxPublisherTest {

    @Mock
    private OutboxClaimService outboxClaimService;
    @Mock
    private OutboxMessageTransport outboxMessageTransport;
    @Mock
    private OutboxResultService outboxResultService;

    private OutboxPublisher publisher;
    private final ObjectMapper objectMapper = new ObjectMapper();

    @BeforeEach
    void setUp() {
        publisher = new OutboxPublisher(
                outboxClaimService,
                outboxMessageTransport,
                outboxResultService,
                50
        );
    }

    private ClaimedOutboxEvent sampleClaimed(int attempt) {
        UUID deliveryId = UUID.randomUUID();
        return new ClaimedOutboxEvent(
                UUID.randomUUID(),
                deliveryId,
                "delivery.ready",
                objectMapper.createObjectNode().put("deliveryId", deliveryId.toString()),
                UUID.randomUUID(),
                attempt
        );
    }

    @Test
    void publishesClaimedBatchAndRecordsSuccessAndFailureIndependently() {
        ClaimedOutboxEvent first = sampleClaimed(1);
        ClaimedOutboxEvent second = sampleClaimed(2);

        when(outboxClaimService.claimPendingOutboxEvents(50)).thenReturn(List.of(first, second));
        doThrow(new IllegalStateException("Kafka unavailable"))
                .when(outboxMessageTransport).publish(first);

        publisher.publishPendingEvents();

        verify(outboxResultService).recordFailure(
                first.id(),
                first.leaseToken(),
                1,
                "IllegalStateException: Kafka unavailable"
        );
        verify(outboxMessageTransport).publish(second);
        verify(outboxResultService).markPublished(second.id(), second.leaseToken());
    }
}
