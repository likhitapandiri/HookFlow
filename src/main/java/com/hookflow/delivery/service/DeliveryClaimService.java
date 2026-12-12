package com.hookflow.delivery.service;

import com.hookflow.common.time.TimeService;
import com.hookflow.delivery.dto.ClaimedDelivery;
import com.hookflow.delivery.entity.Delivery;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Service
public class DeliveryClaimService {

    @PersistenceContext
    private EntityManager entityManager;

    private final TimeService timeService;
    private final Duration minLeaseDuration;
    private final Duration leaseBuffer;

    public DeliveryClaimService(TimeService timeService) {
        this(timeService, Duration.ofSeconds(45), Duration.ofSeconds(15));
    }

    @Autowired
    public DeliveryClaimService(
            TimeService timeService,
            @Value("${hookflow.delivery.worker.lease-duration:45s}") Duration minLeaseDuration,
            @Value("${hookflow.delivery.worker.lease-buffer:15s}") Duration leaseBuffer
    ) {
        this.timeService = timeService;
        this.minLeaseDuration = minLeaseDuration;
        this.leaseBuffer = leaseBuffer;
    }

    @Transactional
    public List<ClaimedDelivery> claimPendingDeliveries(int batchSize) {
        if (batchSize <= 0) {
            throw new IllegalArgumentException("Batch size must be greater than zero");
        }

        Instant now = timeService.now();

        List<?> rows = entityManager.createNativeQuery("""
                SELECT id
                FROM deliveries
                WHERE status = 'PENDING'
                  AND (
                      next_attempt_at IS NULL
                      OR next_attempt_at <= :now
                  )
                ORDER BY created_at ASC, id ASC
                LIMIT :batchSize
                FOR UPDATE SKIP LOCKED
                """)
                .setParameter("batchSize", batchSize)
                .setParameter("now", now)
                .getResultList();

        return claimByIds(rows, "d.createdAt ASC, d.id ASC");
    }

    @Transactional
    public List<ClaimedDelivery> claimDueRetries(int batchSize) {
        if (batchSize <= 0) {
            throw new IllegalArgumentException("Batch size must be greater than zero");
        }

        Instant now = timeService.now();

        List<?> rows = entityManager.createNativeQuery("""
                SELECT id
                FROM deliveries
                WHERE status = 'PENDING'
                  AND next_attempt_at IS NOT NULL
                  AND next_attempt_at <= :now
                ORDER BY next_attempt_at ASC, created_at ASC, id ASC
                LIMIT :batchSize
                FOR UPDATE SKIP LOCKED
                """)
                .setParameter("batchSize", batchSize)
                .setParameter("now", now)
                .getResultList();

        return claimByIds(rows, "d.nextAttemptAt ASC, d.createdAt ASC, d.id ASC");
    }

    @Transactional
    public Optional<ClaimedDelivery> claimPendingDeliveryById(UUID deliveryId) {
        if (deliveryId == null) {
            throw new IllegalArgumentException("Delivery ID is required");
        }

        Instant now = timeService.now();

        List<?> rows = entityManager.createNativeQuery("""
                SELECT id
                FROM deliveries
                WHERE id = :deliveryId
                  AND status = 'PENDING'
                  AND (
                      next_attempt_at IS NULL
                      OR next_attempt_at <= :now
                  )
                FOR UPDATE SKIP LOCKED
                """)
                .setParameter("deliveryId", deliveryId)
                .setParameter("now", now)
                .getResultList();

        List<ClaimedDelivery> claimed = claimByIds(rows, "d.id ASC");
        return claimed.isEmpty() ? Optional.empty() : Optional.of(claimed.get(0));
    }

    private List<ClaimedDelivery> claimByIds(List<?> rows, String orderByClause) {
        List<UUID> deliveryIds = rows.stream()
                .map(UUID.class::cast)
                .toList();

        if (deliveryIds.isEmpty()) {
            return List.of();
        }

        List<Delivery> deliveries = entityManager.createQuery("""
                SELECT d
                FROM Delivery d
                JOIN FETCH d.event
                JOIN FETCH d.endpoint
                WHERE d.id IN :ids
                ORDER BY\s""" + orderByClause, Delivery.class)
                .setParameter("ids", deliveryIds)
                .getResultList();

        Instant claimedAt = timeService.now();
        String workerId = Thread.currentThread().getName();

        List<ClaimedDelivery> claimed = deliveries.stream()
                .map(delivery -> {
                    UUID leaseToken = UUID.randomUUID();
                    Instant leaseExpiresAt = calculateLeaseExpiresAt(
                            claimedAt,
                            delivery.getEndpoint().getTimeoutMs()
                    );
                    delivery.claimWithLease(leaseToken, workerId, claimedAt, leaseExpiresAt);
                    return toClaimedDelivery(delivery, leaseToken);
                })
                .toList();

        entityManager.flush();
        return claimed;
    }

    public Instant calculateLeaseExpiresAt(Instant claimedAt, int endpointTimeoutMs) {
        long leaseMs = Math.max(
                minLeaseDuration.toMillis(),
                endpointTimeoutMs + leaseBuffer.toMillis()
        );
        return claimedAt.plusMillis(leaseMs);
    }

    private ClaimedDelivery toClaimedDelivery(Delivery delivery, UUID leaseToken) {
        return new ClaimedDelivery(
                delivery.getId(),
                delivery.getEvent().getId(),
                delivery.getEvent().getEventType(),
                delivery.getEvent().getPayload().deepCopy(),
                delivery.getEvent().getCreatedAt(),
                delivery.getEndpoint().getId(),
                delivery.getEndpoint().getUrl(),
                delivery.getEndpoint().getTimeoutMs(),
                leaseToken
        );
    }
}
