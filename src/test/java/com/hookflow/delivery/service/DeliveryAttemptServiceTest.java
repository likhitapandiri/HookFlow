package com.hookflow.delivery.service;

import com.hookflow.common.time.TimeService;
import com.hookflow.delivery.dto.AttemptContext;
import com.hookflow.delivery.entity.Delivery;
import com.hookflow.delivery.entity.DeliveryAttempt;
import com.hookflow.delivery.entity.DeliveryAttemptStatus;
import com.hookflow.delivery.entity.DeliveryStatus;
import com.hookflow.delivery.repository.DeliveryAttemptRepository;
import com.hookflow.delivery.repository.DeliveryRepository;
import com.hookflow.endpoint.entity.WebhookEndpoint;
import com.hookflow.event.entity.Event;
import com.hookflow.event.entity.EventStatus;
import com.hookflow.tenant.entity.Tenant;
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
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class DeliveryAttemptServiceTest {

    @Mock
    private DeliveryRepository deliveryRepository;
    @Mock
    private DeliveryAttemptRepository attemptRepository;
    @Mock
    private TimeService timeService;

    private DeliveryAttemptService service;
    private final ObjectMapper objectMapper = new ObjectMapper();
    private final Instant now = Instant.parse("2026-12-08T10:00:00Z");

    @BeforeEach
    void setUp() {
        service = new DeliveryAttemptService(
                deliveryRepository,
                attemptRepository,
                new DeliveryRetryPolicy(),
                timeService
        );
    }

    private Delivery processingDelivery() {
        Tenant tenant = new Tenant("Acme", now);
        WebhookEndpoint endpoint = new WebhookEndpoint(tenant, "https://example.com", null, 5000, "enc", now);
        Event event = new Event(
                UUID.randomUUID(),
                UUID.randomUUID(),
                "payment.success",
                objectMapper.createObjectNode().put("id", "PAY-1"),
                EventStatus.ACCEPTED,
                now
        );
        Delivery delivery = new Delivery(UUID.randomUUID(), event, endpoint, now);
        delivery.claimWithLease(UUID.randomUUID(), "worker-1", now, now.plusSeconds(45));
        return delivery;
    }

    @Test
    void startAttemptCreatesInProgressAttemptWhenLeaseMatches() {
        Delivery delivery = processingDelivery();
        when(deliveryRepository.findByIdForUpdate(delivery.getId())).thenReturn(Optional.of(delivery));
        when(timeService.now()).thenReturn(now);

        AttemptContext context = service.startAttempt(delivery.getId(), delivery.getLeaseToken());

        assertThat(context.attemptNumber()).isEqualTo(1);
        assertThat(delivery.getAttemptCount()).isEqualTo(1);
        verify(attemptRepository).save(any(DeliveryAttempt.class));
    }

    @Test
    void rejectsAttemptOperationsWhenLeaseTokenIsStale() {
        Delivery delivery = processingDelivery();
        UUID staleLeaseToken = UUID.randomUUID();
        when(deliveryRepository.findByIdForUpdate(delivery.getId())).thenReturn(Optional.of(delivery));

        assertThatThrownBy(() -> service.startAttempt(delivery.getId(), staleLeaseToken))
                .isInstanceOf(StaleDeliveryLeaseException.class);
    }

    @Test
    void markSucceededUpdatesAttemptAndMarksDeliveryDelivered() {
        Delivery delivery = processingDelivery();
        UUID leaseToken = delivery.getLeaseToken();
        delivery.beginAttempt(now);
        DeliveryAttempt attempt = new DeliveryAttempt(UUID.randomUUID(), delivery, 1, now);

        when(deliveryRepository.findByIdForUpdate(delivery.getId())).thenReturn(Optional.of(delivery));
        when(attemptRepository.findById(attempt.getId())).thenReturn(Optional.of(attempt));
        when(timeService.now()).thenReturn(now.plusSeconds(1));

        service.markSucceeded(delivery.getId(), attempt.getId(), leaseToken, 200, "{\"ok\":true}");

        assertThat(attempt.getStatus()).isEqualTo(DeliveryAttemptStatus.SUCCEEDED);
        assertThat(attempt.getResponseBody()).isEqualTo("{\"ok\":true}");
        assertThat(delivery.getStatus()).isEqualTo(DeliveryStatus.DELIVERED);
        assertThat(delivery.getLeaseToken()).isNull();
    }

    @Test
    void markFailedSchedulesRetryOn503WhenAttemptsRemain() {
        Delivery delivery = processingDelivery();
        UUID leaseToken = delivery.getLeaseToken();
        delivery.beginAttempt(now);
        DeliveryAttempt attempt = new DeliveryAttempt(UUID.randomUUID(), delivery, 1, now);
        Instant completedAt = now.plusSeconds(1);

        when(deliveryRepository.findByIdForUpdate(delivery.getId())).thenReturn(Optional.of(delivery));
        when(attemptRepository.findById(attempt.getId())).thenReturn(Optional.of(attempt));
        when(timeService.now()).thenReturn(completedAt);

        service.markFailed(
                delivery.getId(),
                attempt.getId(),
                leaseToken,
                503,
                "busy",
                "Endpoint returned HTTP 503"
        );

        assertThat(attempt.getStatus()).isEqualTo(DeliveryAttemptStatus.FAILED);
        assertThat(delivery.getStatus()).isEqualTo(DeliveryStatus.PENDING);
        assertThat(delivery.getNextAttemptAt()).isEqualTo(completedAt.plusSeconds(5));
        assertThat(delivery.getLeaseToken()).isNull();
    }

    @Test
    void markFailedMarksPermanentlyFailedOnHttp400() {
        Delivery delivery = processingDelivery();
        UUID leaseToken = delivery.getLeaseToken();
        delivery.beginAttempt(now);
        DeliveryAttempt attempt = new DeliveryAttempt(UUID.randomUUID(), delivery, 1, now);

        when(deliveryRepository.findByIdForUpdate(delivery.getId())).thenReturn(Optional.of(delivery));
        when(attemptRepository.findById(attempt.getId())).thenReturn(Optional.of(attempt));
        when(timeService.now()).thenReturn(now.plusSeconds(1));

        service.markFailed(
                delivery.getId(),
                attempt.getId(),
                leaseToken,
                400,
                "bad payload",
                "Endpoint returned HTTP 400"
        );

        assertThat(delivery.getStatus()).isEqualTo(DeliveryStatus.FAILED);
        assertThat(delivery.getNextAttemptAt()).isNull();
        assertThat(delivery.getLeaseToken()).isNull();
    }

    @Test
    void markFailedHonorsRetryAfterHeaderAndTransitionsToFailedWhenMaxAttemptsExhausted() {
        Tenant tenant = new Tenant("Acme", now);
        WebhookEndpoint endpoint = new WebhookEndpoint(tenant, "https://example.com", null, 5000, "enc", now);
        Event event = new Event(
                UUID.randomUUID(),
                UUID.randomUUID(),
                "payment.success",
                objectMapper.createObjectNode().put("id", "PAY-1"),
                EventStatus.ACCEPTED,
                now
        );
        Delivery delivery = new Delivery(UUID.randomUUID(), event, endpoint, 2, now);
        UUID lease1 = UUID.randomUUID();
        delivery.claimWithLease(lease1, "worker-1", now, now.plusSeconds(45));
        delivery.beginAttempt(now);
        DeliveryAttempt attempt1 = new DeliveryAttempt(UUID.randomUUID(), delivery, 1, now);
        Instant t1 = now.plusSeconds(1);

        when(deliveryRepository.findByIdForUpdate(delivery.getId())).thenReturn(Optional.of(delivery));
        when(attemptRepository.findById(attempt1.getId())).thenReturn(Optional.of(attempt1));
        when(timeService.now()).thenReturn(t1);

        service.markFailed(
                delivery.getId(),
                attempt1.getId(),
                lease1,
                429,
                "too many requests",
                "Transient HTTP 429",
                true,
                "30"
        );

        assertThat(delivery.getStatus()).isEqualTo(DeliveryStatus.PENDING);
        assertThat(delivery.getNextAttemptAt()).isEqualTo(t1.plusSeconds(30));

        // Attempt 2 exhausts maxAttempts (2) -> terminal FAILED with nextAttemptAt cleared
        UUID lease2 = UUID.randomUUID();
        Instant t2 = t1.plusSeconds(30);
        delivery.claimWithLease(lease2, "worker-2", t2, t2.plusSeconds(45));
        delivery.beginAttempt(t2);
        DeliveryAttempt attempt2 = new DeliveryAttempt(UUID.randomUUID(), delivery, 2, t2);
        Instant t3 = t2.plusSeconds(1);

        when(attemptRepository.findById(attempt2.getId())).thenReturn(Optional.of(attempt2));
        when(timeService.now()).thenReturn(t3);

        service.markFailed(
                delivery.getId(),
                attempt2.getId(),
                lease2,
                503,
                "still unavailable",
                "Transient HTTP 503",
                true,
                "15"
        );

        assertThat(delivery.getStatus()).isEqualTo(DeliveryStatus.FAILED);
        assertThat(delivery.getAttemptCount()).isEqualTo(2);
        assertThat(delivery.getNextAttemptAt()).isNull();
        assertThat(delivery.getProcessedAt()).isEqualTo(t3);
    }
}
