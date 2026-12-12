package com.hookflow.delivery.service;

import com.hookflow.common.time.TimeService;
import com.hookflow.delivery.entity.Delivery;
import com.hookflow.delivery.entity.DeliveryAttempt;
import com.hookflow.delivery.entity.DeliveryAttemptStatus;
import com.hookflow.delivery.repository.DeliveryAttemptRepository;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Recovers deliveries whose worker leases expired (e.g., due to worker crash or
 * container termination) and closes any orphaned {@code IN_PROGRESS} attempt rows.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class DeliveryLeaseRecoveryService {

    private static final String LEASE_EXPIRED_ERROR = "Worker lease expired before completion";

    @PersistenceContext
    private EntityManager entityManager;

    private final DeliveryAttemptRepository attemptRepository;
    private final DeliveryRetryPolicy retryPolicy;
    private final TimeService timeService;

    @Transactional
    public int recoverExpiredLeases(int batchSize) {
        if (batchSize <= 0) {
            throw new IllegalArgumentException("Batch size must be greater than zero");
        }

        Instant now = timeService.now();

        List<?> rows = entityManager.createNativeQuery("""
                SELECT id
                FROM deliveries
                WHERE status = 'PROCESSING'
                  AND lease_expires_at IS NOT NULL
                  AND lease_expires_at <= :now
                ORDER BY lease_expires_at ASC, id ASC
                LIMIT :batchSize
                FOR UPDATE SKIP LOCKED
                """)
                .setParameter("now", now)
                .setParameter("batchSize", batchSize)
                .getResultList();

        List<UUID> expiredIds = rows.stream()
                .map(UUID.class::cast)
                .toList();

        if (expiredIds.isEmpty()) {
            return 0;
        }

        List<Delivery> deliveries = entityManager.createQuery("""
                SELECT d
                FROM Delivery d
                WHERE d.id IN :ids
                ORDER BY d.leaseExpiresAt ASC, d.id ASC
                """, Delivery.class)
                .setParameter("ids", expiredIds)
                .getResultList();

        for (Delivery delivery : deliveries) {
            List<DeliveryAttempt> openAttempts = attemptRepository.findByDelivery_IdAndStatus(
                    delivery.getId(),
                    DeliveryAttemptStatus.IN_PROGRESS
            );

            for (DeliveryAttempt attempt : openAttempts) {
                attempt.markFailed(null, null, LEASE_EXPIRED_ERROR, now);
            }

            Instant nextAttemptAt = delivery.getAttemptCount() == 0
                    ? now
                    : retryPolicy.calculateNextAttemptAt(delivery.getAttemptCount(), now);

            delivery.recoverExpiredLease(now, nextAttemptAt, LEASE_EXPIRED_ERROR);

            log.warn(
                    "Recovered expired lease for delivery {} (newStatus={}, attemptCount={}/{}, nextAttemptAt={})",
                    delivery.getId(),
                    delivery.getStatus(),
                    delivery.getAttemptCount(),
                    delivery.getMaxAttempts(),
                    delivery.getNextAttemptAt()
            );
        }

        entityManager.flush();
        return deliveries.size();
    }
}
