package com.hookflow.outbox.service;

import com.hookflow.common.time.TimeService;
import com.hookflow.outbox.entity.OutboxEvent;
import com.hookflow.outbox.entity.OutboxStatus;
import com.hookflow.outbox.repository.OutboxEventRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class OutboxResultServiceTest {

    @Mock
    private OutboxEventRepository outboxEventRepository;
    @Mock
    private TimeService timeService;

    private OutboxResultService service;
    private final ObjectMapper objectMapper = new ObjectMapper();
    private final Instant now = Instant.parse("2026-12-09T10:00:00Z");

    @BeforeEach
    void setUp() {
        service = new OutboxResultService(outboxEventRepository, timeService, 5, 300);
    }

    private OutboxEvent claimedEvent(UUID leaseToken) {
        UUID deliveryId = UUID.randomUUID();
        OutboxEvent event = new OutboxEvent(
                UUID.randomUUID(),
                deliveryId,
                "delivery.ready",
                objectMapper.createObjectNode().put("deliveryId", deliveryId.toString()),
                now
        );
        event.claimForPublish(leaseToken, now, now.plusSeconds(30));
        return event;
    }

    @Test
    void marksPublishedWhenLeaseMatches() {
        UUID leaseToken = UUID.randomUUID();
        OutboxEvent event = claimedEvent(leaseToken);

        when(outboxEventRepository.findByIdForUpdate(event.getId())).thenReturn(Optional.of(event));
        when(timeService.now()).thenReturn(now.plusSeconds(1));

        service.markPublished(event.getId(), leaseToken);

        assertThat(event.getStatus()).isEqualTo(OutboxStatus.PUBLISHED);
        assertThat(event.getPublishedAt()).isEqualTo(now.plusSeconds(1));
    }

    @Test
    void skipsMarkPublishedWhenLeaseIsStale() {
        UUID activeLease = UUID.randomUUID();
        UUID staleLease = UUID.randomUUID();
        OutboxEvent event = claimedEvent(activeLease);

        when(outboxEventRepository.findByIdForUpdate(event.getId())).thenReturn(Optional.of(event));

        service.markPublished(event.getId(), staleLease);

        assertThat(event.getStatus()).isEqualTo(OutboxStatus.PENDING);
        assertThat(event.getLeaseToken()).isEqualTo(activeLease);
    }

    @Test
    void recordsFailureWithExponentialBackoff() {
        UUID leaseToken = UUID.randomUUID();
        OutboxEvent event = claimedEvent(leaseToken);

        when(outboxEventRepository.findByIdForUpdate(event.getId())).thenReturn(Optional.of(event));
        when(timeService.now()).thenReturn(now.plusSeconds(2));

        service.recordFailure(event.getId(), leaseToken, 3, "Broker down");

        assertThat(event.getStatus()).isEqualTo(OutboxStatus.PENDING);
        assertThat(event.getLastError()).isEqualTo("Broker down");
        assertThat(event.getNextAttemptAt()).isEqualTo(now.plusSeconds(22));
    }
}
