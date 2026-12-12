package com.hookflow.event.service;

import com.hookflow.common.exception.IdempotencyConflictException;
import com.hookflow.event.dto.PublishEventRequest;
import com.hookflow.event.dto.PublishEventResponse;
import com.hookflow.event.entity.Event;
import com.hookflow.event.entity.EventStatus;
import com.hookflow.security.TenantPrincipal;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class EventPublishingServiceImplTest {

    @Mock
    private EventPersistenceService persistenceService;

    private final ObjectMapper objectMapper = new ObjectMapper();
    private EventIdempotencyService idempotencyService;
    private EventPublishingServiceImpl service;

    @BeforeEach
    void setUp() {
        idempotencyService = new EventIdempotencyService(objectMapper);
        service = new EventPublishingServiceImpl(idempotencyService, persistenceService);
    }

    @Test
    void publishEventWithoutIdempotencyKeyPersistsLowercaseEventType() {
        Instant now = Instant.parse("2026-12-08T10:00:00Z");
        UUID tenantId = UUID.randomUUID();
        UUID eventId = UUID.randomUUID();
        TenantPrincipal principal = new TenantPrincipal(tenantId, "Acme");
        var payload = objectMapper.createObjectNode().put("paymentId", "PAY-1001");
        PublishEventRequest request = new PublishEventRequest("Payment.Success", payload);

        when(persistenceService.persistEventAndDeliveries(
                eq(tenantId), eq("payment.success"), eq(payload), isNull(), isNull()
        )).thenReturn(new Event(eventId, tenantId, "payment.success", payload, EventStatus.ACCEPTED, now));

        PublishEventResponse response = service.publishEvent(principal, request);

        assertThat(response.eventId()).isEqualTo(eventId);
        assertThat(response.eventType()).isEqualTo("payment.success");
        assertThat(response.status()).isEqualTo("ACCEPTED");
        assertThat(response.createdAt()).isEqualTo(now);
        assertThat(response.duplicate()).isFalse();
    }

    @Test
    void publishEventRejectsNonObjectJsonPayload() {
        TenantPrincipal principal = new TenantPrincipal(UUID.randomUUID(), "Acme");
        var arrayPayload = objectMapper.createArrayNode().add("item1");
        PublishEventRequest request = new PublishEventRequest("payment.success", arrayPayload);

        assertThatThrownBy(() -> service.publishEvent(principal, request))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Payload must be a JSON object");
    }

    @Test
    void returnsOriginalEventOnRepeatedIdempotencyKey() {
        Instant createdAt = Instant.parse("2026-12-12T10:00:00Z");
        UUID tenantId = UUID.randomUUID();
        UUID existingEventId = UUID.randomUUID();
        TenantPrincipal principal = new TenantPrincipal(tenantId, "Acme");

        var payload = objectMapper.createObjectNode().put("paymentId", "PAY-101").put("amount", 1500);
        String hash = idempotencyService.computeRequestHash("payment.success", payload);
        Event existing = new Event(
                existingEventId, tenantId, "payment.success", payload,
                EventStatus.ACCEPTED, "pay-101", hash, createdAt
        );

        when(persistenceService.findExistingByIdempotencyKey(tenantId, "pay-101"))
                .thenReturn(Optional.of(existing));

        PublishEventResponse response = service.publishEvent(
                principal,
                new PublishEventRequest("payment.success", payload),
                "pay-101"
        );

        assertThat(response.eventId()).isEqualTo(existingEventId);
        assertThat(response.duplicate()).isTrue();
        verify(persistenceService, never()).persistEventAndDeliveries(any(), any(), any(), any(), any());
    }

    @Test
    void throwsConflictWhenIdempotencyKeyReusedWithDifferentPayload() {
        UUID tenantId = UUID.randomUUID();
        TenantPrincipal principal = new TenantPrincipal(tenantId, "Acme");

        var originalPayload = objectMapper.createObjectNode().put("amount", 1500);
        var differentPayload = objectMapper.createObjectNode().put("amount", 9999);
        String originalHash = idempotencyService.computeRequestHash("payment.success", originalPayload);

        Event existing = new Event(
                UUID.randomUUID(), tenantId, "payment.success", originalPayload,
                EventStatus.ACCEPTED, "pay-101", originalHash, Instant.now()
        );
        when(persistenceService.findExistingByIdempotencyKey(tenantId, "pay-101"))
                .thenReturn(Optional.of(existing));

        assertThatThrownBy(() -> service.publishEvent(
                principal,
                new PublishEventRequest("payment.success", differentPayload),
                "pay-101"
        )).isInstanceOf(IdempotencyConflictException.class);
    }

    @Test
    void recoversWinnerEventWhenConcurrentDuplicateHitsUniqueConstraint() {
        Instant createdAt = Instant.parse("2026-12-12T10:00:00Z");
        UUID tenantId = UUID.randomUUID();
        UUID winnerId = UUID.randomUUID();
        TenantPrincipal principal = new TenantPrincipal(tenantId, "Acme");

        var payload = objectMapper.createObjectNode().put("paymentId", "PAY-101");
        String hash = idempotencyService.computeRequestHash("payment.success", payload);
        Event winner = new Event(
                winnerId, tenantId, "payment.success", payload,
                EventStatus.ACCEPTED, "pay-101", hash, createdAt
        );

        when(persistenceService.findExistingByIdempotencyKey(tenantId, "pay-101"))
                .thenReturn(Optional.empty())
                .thenReturn(Optional.of(winner));
        when(persistenceService.persistEventAndDeliveries(
                tenantId, "payment.success", payload, "pay-101", hash
        )).thenThrow(new DataIntegrityViolationException("uq_events_tenant_idempotency_key"));

        PublishEventResponse response = service.publishEvent(
                principal,
                new PublishEventRequest("payment.success", payload),
                "pay-101"
        );

        assertThat(response.eventId()).isEqualTo(winnerId);
        assertThat(response.duplicate()).isTrue();
    }
}
