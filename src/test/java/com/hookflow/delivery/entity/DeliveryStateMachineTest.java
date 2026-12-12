package com.hookflow.delivery.entity;

import com.hookflow.endpoint.entity.WebhookEndpoint;
import com.hookflow.event.entity.Event;
import com.hookflow.event.entity.EventStatus;
import com.hookflow.tenant.entity.Tenant;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DeliveryStateMachineTest {

    private final ObjectMapper objectMapper = new ObjectMapper();

    private Delivery newPendingDelivery() {
        Instant now = Instant.parse("2026-12-08T00:00:00Z");
        Tenant tenant = new Tenant("Acme", now);
        WebhookEndpoint endpoint = new WebhookEndpoint(
                tenant,
                "https://example.com/hook",
                "desc",
                5000,
                "enc",
                now
        );
        Event event = new Event(
                UUID.randomUUID(),
                UUID.randomUUID(),
                "payment.success",
                objectMapper.createObjectNode().put("id", "PAY-1"),
                EventStatus.ACCEPTED,
                now
        );
        return new Delivery(UUID.randomUUID(), event, endpoint, now);
    }

    @Test
    void transitionsPendingToProcessingToDelivered() {
        Instant t1 = Instant.parse("2026-12-08T00:00:01Z");
        Instant t2 = Instant.parse("2026-12-08T00:00:02Z");
        Delivery delivery = newPendingDelivery();

        assertThat(delivery.getStatus()).isEqualTo(DeliveryStatus.PENDING);

        delivery.markProcessing(t1);
        assertThat(delivery.getStatus()).isEqualTo(DeliveryStatus.PROCESSING);
        assertThat(delivery.getClaimedAt()).isEqualTo(t1);

        int attemptNumber = delivery.beginAttempt(t1);
        assertThat(attemptNumber).isEqualTo(1);

        delivery.markDelivered(200, t2);
        assertThat(delivery.getStatus()).isEqualTo(DeliveryStatus.DELIVERED);
        assertThat(delivery.getResponseStatus()).isEqualTo(200);
        assertThat(delivery.getProcessedAt()).isEqualTo(t2);
    }

    @Test
    void transitionsProcessingToRetryAndRejectsInvalidTransitions() {
        Instant t1 = Instant.parse("2026-12-08T00:00:01Z");
        Instant retryAt = Instant.parse("2026-12-08T00:00:10Z");
        Delivery delivery = newPendingDelivery();

        assertThatThrownBy(() -> delivery.markDelivered(200, t1))
                .isInstanceOf(IllegalStateException.class);

        delivery.markProcessing(t1);
        delivery.beginAttempt(t1);
        delivery.scheduleRetry(503, "Service Unavailable", retryAt);

        assertThat(delivery.getStatus()).isEqualTo(DeliveryStatus.PENDING);
        assertThat(delivery.getNextAttemptAt()).isEqualTo(retryAt);
        assertThat(delivery.getResponseStatus()).isEqualTo(503);
    }

    @Test
    void enforcesMaxAttemptsLimit() {
        Instant now = Instant.parse("2026-12-08T00:00:00Z");
        Delivery delivery = newPendingDelivery();

        for (int i = 1; i <= 5; i++) {
            delivery.markProcessing(now);
            assertThat(delivery.beginAttempt(now)).isEqualTo(i);
            if (i < 5) {
                delivery.scheduleRetry(500, "err", now.plusSeconds(5));
            }
        }

        assertThatThrownBy(() -> delivery.beginAttempt(now))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Maximum delivery attempts");
    }

    @Test
    void deliveryAttemptTruncatesLongBodiesAndErrors() {
        Instant now = Instant.parse("2026-12-08T00:00:00Z");
        Delivery delivery = newPendingDelivery();
        DeliveryAttempt attempt = new DeliveryAttempt(UUID.randomUUID(), delivery, 1, now);

        String longBody = "x".repeat(5000);
        String longError = "e".repeat(3000);

        attempt.markFailed(500, longBody, longError, now.plusSeconds(1));

        assertThat(attempt.getStatus()).isEqualTo(DeliveryAttemptStatus.FAILED);
        assertThat(attempt.getResponseBody()).hasSize(4000);
        assertThat(attempt.getErrorMessage()).hasSize(2000);
    }

    @Test
    void claimsWithLeaseAndRecoversExpiredLeaseBeforeAndAtMaxAttempts() {
        Instant now = Instant.parse("2026-12-08T00:00:00Z");
        UUID leaseToken = UUID.randomUUID();
        Delivery delivery = newPendingDelivery();

        delivery.claimWithLease(leaseToken, "worker-1", now, now.plusSeconds(45));
        assertThat(delivery.getStatus()).isEqualTo(DeliveryStatus.PROCESSING);
        assertThat(delivery.getLeaseToken()).isEqualTo(leaseToken);
        assertThat(delivery.getClaimedBy()).isEqualTo("worker-1");
        assertThat(delivery.hasActiveLease(leaseToken)).isTrue();
        assertThat(delivery.hasActiveLease(UUID.randomUUID())).isFalse();

        delivery.recoverExpiredLease(now.plusSeconds(50), now.plusSeconds(55), "Lease expired");
        assertThat(delivery.getStatus()).isEqualTo(DeliveryStatus.PENDING);
        assertThat(delivery.getLeaseToken()).isNull();
        assertThat(delivery.getLeaseExpiresAt()).isNull();
        assertThat(delivery.getClaimedBy()).isNull();
        assertThat(delivery.getNextAttemptAt()).isEqualTo(now.plusSeconds(55));

        for (int i = 1; i <= 5; i++) {
            delivery.claimWithLease(UUID.randomUUID(), "worker-1", now, now.plusSeconds(45));
            delivery.beginAttempt(now);
            if (i < 5) {
                delivery.scheduleRetry(503, "retry", now.plusSeconds(5));
            }
        }

        delivery.recoverExpiredLease(now.plusSeconds(60), now.plusSeconds(65), "Max attempts exhausted");
        assertThat(delivery.getStatus()).isEqualTo(DeliveryStatus.FAILED);
        assertThat(delivery.getProcessedAt()).isEqualTo(now.plusSeconds(60));
        assertThat(delivery.getNextAttemptAt()).isNull();
    }
}
