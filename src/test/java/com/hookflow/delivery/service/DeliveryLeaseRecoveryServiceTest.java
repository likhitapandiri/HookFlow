package com.hookflow.delivery.service;

import com.hookflow.common.time.TimeService;
import com.hookflow.delivery.entity.Delivery;
import com.hookflow.delivery.entity.DeliveryAttempt;
import com.hookflow.delivery.entity.DeliveryAttemptStatus;
import com.hookflow.delivery.entity.DeliveryStatus;
import com.hookflow.delivery.repository.DeliveryAttemptRepository;
import com.hookflow.endpoint.entity.WebhookEndpoint;
import com.hookflow.event.entity.Event;
import com.hookflow.event.entity.EventStatus;
import com.hookflow.tenant.entity.Tenant;
import jakarta.persistence.EntityManager;
import jakarta.persistence.Query;
import jakarta.persistence.TypedQuery;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class DeliveryLeaseRecoveryServiceTest {

    @Mock
    private EntityManager entityManager;
    @Mock
    private DeliveryAttemptRepository attemptRepository;
    @Mock
    private TimeService timeService;

    private DeliveryLeaseRecoveryService recoveryService;
    private final ObjectMapper objectMapper = new ObjectMapper();
    private final Instant now = Instant.parse("2026-12-12T10:05:00Z");

    @BeforeEach
    void setUp() {
        recoveryService = new DeliveryLeaseRecoveryService(
                attemptRepository,
                new DeliveryRetryPolicy(),
                timeService
        );
        ReflectionTestUtils.setField(recoveryService, "entityManager", entityManager);
    }

    private Delivery expiredProcessingDelivery(int startedAttempts) {
        Instant claimedAt = now.minusSeconds(120);
        Tenant tenant = new Tenant("Acme", claimedAt);
        WebhookEndpoint endpoint = new WebhookEndpoint(tenant, "https://example.com", null, 5000, "enc", claimedAt);
        Event event = new Event(
                UUID.randomUUID(),
                UUID.randomUUID(),
                "payment.success",
                objectMapper.createObjectNode().put("id", "PAY-1"),
                EventStatus.ACCEPTED,
                claimedAt
        );
        Delivery delivery = new Delivery(UUID.randomUUID(), event, endpoint, claimedAt);
        for (int i = 0; i < startedAttempts; i++) {
            delivery.claimWithLease(UUID.randomUUID(), "dead-worker", claimedAt, claimedAt.plusSeconds(45));
            delivery.beginAttempt(claimedAt);
            if (i < startedAttempts - 1) {
                delivery.scheduleRetry(503, "err", claimedAt);
            }
        }
        if (startedAttempts == 0) {
            delivery.claimWithLease(UUID.randomUUID(), "dead-worker", claimedAt, claimedAt.plusSeconds(45));
        }
        return delivery;
    }

    @SuppressWarnings("unchecked")
    private void stubQueries(List<Delivery> deliveries) {
        Query nativeQuery = mock(Query.class);
        when(entityManager.createNativeQuery(anyString())).thenReturn(nativeQuery);
        when(nativeQuery.setParameter(anyString(), any())).thenReturn(nativeQuery);
        List<UUID> ids = deliveries.stream().map(Delivery::getId).toList();
        when(nativeQuery.getResultList()).thenReturn(ids);

        if (!deliveries.isEmpty()) {
            TypedQuery<Delivery> typedQuery = mock(TypedQuery.class);
            when(entityManager.createQuery(anyString(), eq(Delivery.class))).thenReturn(typedQuery);
            when(typedQuery.setParameter(anyString(), any())).thenReturn(typedQuery);
            when(typedQuery.getResultList()).thenReturn(deliveries);
        }
    }

    @Test
    void returnsZeroWhenNoExpiredLeasesExist() {
        when(timeService.now()).thenReturn(now);
        stubQueries(List.of());

        int recovered = recoveryService.recoverExpiredLeases(25);

        assertThat(recovered).isZero();
    }

    @Test
    void recoversCrashBeforeAttemptImmediatelyToPending() {
        Delivery delivery = expiredProcessingDelivery(0);
        when(timeService.now()).thenReturn(now);
        stubQueries(List.of(delivery));
        when(attemptRepository.findByDelivery_IdAndStatus(delivery.getId(), DeliveryAttemptStatus.IN_PROGRESS))
                .thenReturn(List.of());

        int recovered = recoveryService.recoverExpiredLeases(25);

        assertThat(recovered).isEqualTo(1);
        assertThat(delivery.getStatus()).isEqualTo(DeliveryStatus.PENDING);
        assertThat(delivery.getNextAttemptAt()).isEqualTo(now);
        assertThat(delivery.getLeaseToken()).isNull();
        assertThat(delivery.getLeaseExpiresAt()).isNull();
    }

    @Test
    void closesOrphanAttemptAndSchedulesRetryWhenAttemptsRemain() {
        Delivery delivery = expiredProcessingDelivery(1);
        DeliveryAttempt orphanAttempt = new DeliveryAttempt(
                UUID.randomUUID(),
                delivery,
                1,
                now.minusSeconds(100)
        );

        when(timeService.now()).thenReturn(now);
        stubQueries(List.of(delivery));
        when(attemptRepository.findByDelivery_IdAndStatus(delivery.getId(), DeliveryAttemptStatus.IN_PROGRESS))
                .thenReturn(List.of(orphanAttempt));

        int recovered = recoveryService.recoverExpiredLeases(25);

        assertThat(recovered).isEqualTo(1);
        assertThat(orphanAttempt.getStatus()).isEqualTo(DeliveryAttemptStatus.FAILED);
        assertThat(orphanAttempt.getCompletedAt()).isEqualTo(now);
        assertThat(delivery.getStatus()).isEqualTo(DeliveryStatus.PENDING);
        assertThat(delivery.getNextAttemptAt()).isEqualTo(now.plusSeconds(5));
    }

    @Test
    void marksDeliveryPermanentlyFailedWhenMaxAttemptsReached() {
        Delivery delivery = expiredProcessingDelivery(5);
        DeliveryAttempt orphanAttempt = new DeliveryAttempt(
                UUID.randomUUID(),
                delivery,
                5,
                now.minusSeconds(100)
        );

        when(timeService.now()).thenReturn(now);
        stubQueries(List.of(delivery));
        when(attemptRepository.findByDelivery_IdAndStatus(delivery.getId(), DeliveryAttemptStatus.IN_PROGRESS))
                .thenReturn(List.of(orphanAttempt));

        int recovered = recoveryService.recoverExpiredLeases(25);

        assertThat(recovered).isEqualTo(1);
        assertThat(orphanAttempt.getStatus()).isEqualTo(DeliveryAttemptStatus.FAILED);
        assertThat(delivery.getStatus()).isEqualTo(DeliveryStatus.FAILED);
        assertThat(delivery.getProcessedAt()).isEqualTo(now);
        assertThat(delivery.getNextAttemptAt()).isNull();
    }
}
