package com.hookflow.outbox.entity;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class OutboxEventTest {

    private final ObjectMapper objectMapper = new ObjectMapper();

    private OutboxEvent newPendingOutboxEvent() {
        Instant now = Instant.parse("2026-12-09T10:00:00Z");
        UUID deliveryId = UUID.randomUUID();
        return new OutboxEvent(
                UUID.randomUUID(),
                deliveryId,
                "delivery.ready",
                objectMapper.createObjectNode().put("deliveryId", deliveryId.toString()),
                now
        );
    }

    @Test
    void claimsAndMarksPublishedWhenLeaseMatches() {
        Instant t1 = Instant.parse("2026-12-09T10:00:05Z");
        Instant t2 = Instant.parse("2026-12-09T10:00:06Z");
        UUID leaseToken = UUID.randomUUID();
        OutboxEvent outbox = newPendingOutboxEvent();

        outbox.claimForPublish(leaseToken, t1, t1.plusSeconds(30));
        assertThat(outbox.getPublishAttempts()).isEqualTo(1);
        assertThat(outbox.getLeaseToken()).isEqualTo(leaseToken);
        assertThat(outbox.getLeaseExpiresAt()).isEqualTo(t1.plusSeconds(30));

        outbox.markPublished(leaseToken, t2);
        assertThat(outbox.getStatus()).isEqualTo(OutboxStatus.PUBLISHED);
        assertThat(outbox.getPublishedAt()).isEqualTo(t2);
        assertThat(outbox.getLeaseToken()).isNull();
        assertThat(outbox.getLeaseExpiresAt()).isNull();
    }

    @Test
    void rejectsMarkPublishedOnLeaseMismatch() {
        Instant t1 = Instant.parse("2026-12-09T10:00:05Z");
        OutboxEvent outbox = newPendingOutboxEvent();
        outbox.claimForPublish(UUID.randomUUID(), t1, t1.plusSeconds(30));

        assertThatThrownBy(() -> outbox.markPublished(UUID.randomUUID(), t1.plusSeconds(1)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Lease token mismatch");
    }

    @Test
    void recordsPublishFailureTruncatesErrorAndClearsLease() {
        Instant t1 = Instant.parse("2026-12-09T10:00:05Z");
        Instant retryAt = t1.plusSeconds(10);
        UUID leaseToken = UUID.randomUUID();
        OutboxEvent outbox = newPendingOutboxEvent();

        outbox.claimForPublish(leaseToken, t1, t1.plusSeconds(30));
        outbox.recordPublishFailure(leaseToken, "E".repeat(2500), retryAt);

        assertThat(outbox.getStatus()).isEqualTo(OutboxStatus.PENDING);
        assertThat(outbox.getLastError()).hasSize(2000);
        assertThat(outbox.getNextAttemptAt()).isEqualTo(retryAt);
        assertThat(outbox.getLeaseToken()).isNull();
        assertThat(outbox.getLeaseExpiresAt()).isNull();
    }
}
