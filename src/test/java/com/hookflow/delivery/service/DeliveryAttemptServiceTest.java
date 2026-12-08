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
        delivery.markProcessing(now);
        return delivery;
    }

    @Test
    void startAttemptCreatesInProgressAttempt() {
        Delivery delivery = processingDelivery();
        when(deliveryRepository.findByIdForUpdate(delivery.getId())).thenReturn(Optional.of(delivery));
        when(timeService.now()).thenReturn(now);

        AttemptContext context = service.startAttempt(delivery.getId());

        assertThat(context.attemptNumber()).isEqualTo(1);
        assertThat(delivery.getAttemptCount()).isEqualTo(1);
        verify(attemptRepository).save(any(DeliveryAttempt.class));
    }

    @Test
    void markSucceededUpdatesAttemptAndMarksDeliveryDelivered() {
        Delivery delivery = processingDelivery();
        delivery.beginAttempt(now);
        DeliveryAttempt attempt = new DeliveryAttempt(UUID.randomUUID(), delivery, 1, now);

        when(deliveryRepository.findByIdForUpdate(delivery.getId())).thenReturn(Optional.of(delivery));
        when(attemptRepository.findById(attempt.getId())).thenReturn(Optional.of(attempt));
        when(timeService.now()).thenReturn(now.plusSeconds(1));

        service.markSucceeded(delivery.getId(), attempt.getId(), 200, "{\"ok\":true}");

        assertThat(attempt.getStatus()).isEqualTo(DeliveryAttemptStatus.SUCCEEDED);
        assertThat(attempt.getResponseBody()).isEqualTo("{\"ok\":true}");
        assertThat(delivery.getStatus()).isEqualTo(DeliveryStatus.DELIVERED);
    }

    @Test
    void markFailedSchedulesRetryOn503WhenAttemptsRemain() {
        Delivery delivery = processingDelivery();
        delivery.beginAttempt(now);
        DeliveryAttempt attempt = new DeliveryAttempt(UUID.randomUUID(), delivery, 1, now);
        Instant completedAt = now.plusSeconds(1);

        when(deliveryRepository.findByIdForUpdate(delivery.getId())).thenReturn(Optional.of(delivery));
        when(attemptRepository.findById(attempt.getId())).thenReturn(Optional.of(attempt));
        when(timeService.now()).thenReturn(completedAt);

        service.markFailed(delivery.getId(), attempt.getId(), 503, "busy", "Endpoint returned HTTP 503");

        assertThat(attempt.getStatus()).isEqualTo(DeliveryAttemptStatus.FAILED);
        assertThat(delivery.getStatus()).isEqualTo(DeliveryStatus.PENDING);
        assertThat(delivery.getNextAttemptAt()).isEqualTo(completedAt.plusSeconds(5));
    }

    @Test
    void markFailedMarksPermanentlyFailedOnHttp400() {
        Delivery delivery = processingDelivery();
        delivery.beginAttempt(now);
        DeliveryAttempt attempt = new DeliveryAttempt(UUID.randomUUID(), delivery, 1, now);

        when(deliveryRepository.findByIdForUpdate(delivery.getId())).thenReturn(Optional.of(delivery));
        when(attemptRepository.findById(attempt.getId())).thenReturn(Optional.of(attempt));
        when(timeService.now()).thenReturn(now.plusSeconds(1));

        service.markFailed(delivery.getId(), attempt.getId(), 400, "bad payload", "Endpoint returned HTTP 400");

        assertThat(delivery.getStatus()).isEqualTo(DeliveryStatus.FAILED);
        assertThat(delivery.getNextAttemptAt()).isNull();
    }
}
