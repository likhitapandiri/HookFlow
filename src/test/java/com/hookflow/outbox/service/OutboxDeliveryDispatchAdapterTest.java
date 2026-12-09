package com.hookflow.outbox.service;

import com.hookflow.common.time.TimeService;
import com.hookflow.delivery.dispatch.DeliveryDispatchPayload;
import com.hookflow.outbox.entity.OutboxEvent;
import com.hookflow.outbox.entity.OutboxStatus;
import com.hookflow.outbox.repository.OutboxEventRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class OutboxDeliveryDispatchAdapterTest {

    @Mock
    private OutboxEventRepository outboxEventRepository;
    @Mock
    private TimeService timeService;

    private OutboxDeliveryDispatchAdapter adapter;
    private final ObjectMapper objectMapper = new ObjectMapper();

    @BeforeEach
    void setUp() {
        adapter = new OutboxDeliveryDispatchAdapter(
                outboxEventRepository,
                objectMapper,
                timeService
        );
    }

    @Test
    void persistsPendingOutboxEventsForDispatchPayloads() {
        Instant now = Instant.parse("2026-12-09T10:00:00Z");
        UUID deliveryId = UUID.randomUUID();
        UUID eventId = UUID.randomUUID();
        UUID tenantId = UUID.randomUUID();

        DeliveryDispatchPayload payload = new DeliveryDispatchPayload(
                deliveryId,
                eventId,
                tenantId,
                "payment.success",
                now
        );

        when(timeService.now()).thenReturn(now);

        adapter.dispatch(List.of(payload));

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<OutboxEvent>> captor = ArgumentCaptor.forClass(List.class);
        verify(outboxEventRepository).saveAll(captor.capture());

        assertThat(captor.getValue()).hasSize(1);
        OutboxEvent outbox = captor.getValue().get(0);
        assertThat(outbox.getDeliveryId()).isEqualTo(deliveryId);
        assertThat(outbox.getEventType()).isEqualTo(OutboxDeliveryDispatchAdapter.EVENT_TYPE_DELIVERY_READY);
        assertThat(outbox.getStatus()).isEqualTo(OutboxStatus.PENDING);
        assertThat(outbox.getPayload().get("messageId").asString()).isEqualTo(outbox.getId().toString());
        assertThat(outbox.getPayload().get("deliveryId").asString()).isEqualTo(deliveryId.toString());
        assertThat(outbox.getPayload().get("eventId").asString()).isEqualTo(eventId.toString());
        assertThat(outbox.getPayload().get("tenantId").asString()).isEqualTo(tenantId.toString());
        assertThat(outbox.getPayload().get("eventType").asString()).isEqualTo("payment.success");
    }

    @Test
    void ignoresEmptyDispatchList() {
        adapter.dispatch(List.of());
        verifyNoInteractions(outboxEventRepository);
    }
}
