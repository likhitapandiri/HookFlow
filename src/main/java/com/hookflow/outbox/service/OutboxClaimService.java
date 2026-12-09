package com.hookflow.outbox.service;

import com.hookflow.common.time.TimeService;
import com.hookflow.outbox.dto.ClaimedOutboxEvent;
import com.hookflow.outbox.entity.OutboxEvent;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

@Service
public class OutboxClaimService {

    @PersistenceContext
    private EntityManager entityManager;

    private final TimeService timeService;
    private final Duration leaseDuration;

    public OutboxClaimService(
            TimeService timeService,
            @Value("${hookflow.outbox.publisher.lease-duration:30s}") Duration leaseDuration
    ) {
        this.timeService = timeService;
        this.leaseDuration = leaseDuration;
    }

    @Transactional
    public List<ClaimedOutboxEvent> claimPendingOutboxEvents(int batchSize) {
        if (batchSize <= 0) {
            throw new IllegalArgumentException("Batch size must be greater than zero");
        }

        Instant now = timeService.now();
        Instant leaseExpiresAt = now.plus(leaseDuration);

        List<?> rows = entityManager.createNativeQuery("""
                SELECT id
                FROM outbox_events
                WHERE status = 'PENDING'
                  AND (next_attempt_at IS NULL OR next_attempt_at <= :now)
                  AND (lease_expires_at IS NULL OR lease_expires_at <= :now)
                ORDER BY created_at ASC, id ASC
                LIMIT :batchSize
                FOR UPDATE SKIP LOCKED
                """)
                .setParameter("now", now)
                .setParameter("batchSize", batchSize)
                .getResultList();

        List<UUID> outboxIds = rows.stream()
                .map(UUID.class::cast)
                .toList();

        if (outboxIds.isEmpty()) {
            return List.of();
        }

        List<OutboxEvent> events = entityManager.createQuery("""
                SELECT o
                FROM OutboxEvent o
                WHERE o.id IN :ids
                ORDER BY o.createdAt ASC, o.id ASC
                """, OutboxEvent.class)
                .setParameter("ids", outboxIds)
                .getResultList();

        List<ClaimedOutboxEvent> claimed = events.stream()
                .map(event -> {
                    UUID leaseToken = UUID.randomUUID();
                    event.claimForPublish(leaseToken, now, leaseExpiresAt);
                    return new ClaimedOutboxEvent(
                            event.getId(),
                            event.getDeliveryId(),
                            event.getEventType(),
                            event.getPayload().deepCopy(),
                            leaseToken,
                            event.getPublishAttempts()
                    );
                })
                .toList();

        entityManager.flush();
        return claimed;
    }
}
