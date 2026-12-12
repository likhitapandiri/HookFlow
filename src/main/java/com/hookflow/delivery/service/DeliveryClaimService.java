
package com.hookflow.delivery.service;

import com.hookflow.common.time.TimeService;
import com.hookflow.delivery.dto.ClaimedDelivery;
import com.hookflow.delivery.entity.Delivery;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Service
public class DeliveryClaimService {

    @PersistenceContext
    private EntityManager entityManager;

    private final TimeService timeService;

    public DeliveryClaimService(TimeService timeService) {
        this.timeService = timeService;
    }

    @Transactional
    public List<ClaimedDelivery> claimPendingDeliveries(
            int batchSize
    ) {

        if (batchSize <= 0) {
            throw new IllegalArgumentException(
                    "Batch size must be greater than zero"
            );
        }

        // Step 1: Select and lock pending delivery IDs.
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

        List<UUID> deliveryIds = rows.stream()
                .map(UUID.class::cast)
                .toList();

        if (deliveryIds.isEmpty()) {
            return List.of();
        }

        // Step 2: Fetch the delivery and required relationships.
        List<Delivery> deliveries = entityManager.createQuery("""
                SELECT d
                FROM Delivery d
                JOIN FETCH d.event
                JOIN FETCH d.endpoint
                WHERE d.id IN :ids
                ORDER BY d.createdAt ASC, d.id ASC
                """, Delivery.class)
                .setParameter("ids", deliveryIds)
                .getResultList();

        // Step 3: Mark all selected deliveries as PROCESSING.
        Instant claimedAt = timeService.now();

        deliveries.forEach(delivery ->
                delivery.markProcessing(claimedAt)
        );

        // Step 4: Flush status changes before transaction commit.
        //sends the pending SQL updates to PostgreSQL before the transaction commits
        //It does not commit the transaction itself. The row locks are still held at this point
        entityManager.flush();
        //The Spring transaction interceptor commits after this method returns internally, but before the calling worker receives the result

        // Step 5: Return detached data, not JPA entities.
        return deliveries.stream()
                .map(this::toClaimedDelivery)
                .toList();
    }

    @Transactional
    public List<ClaimedDelivery> claimDueRetries(int batchSize) {
        if (batchSize <= 0) {
            throw new IllegalArgumentException(
                    "Batch size must be greater than zero"
            );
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
                ORDER BY d.nextAttemptAt ASC, d.createdAt ASC, d.id ASC
                """, Delivery.class)
                .setParameter("ids", deliveryIds)
                .getResultList();

        Instant claimedAt = timeService.now();
        deliveries.forEach(delivery -> delivery.markProcessing(claimedAt));
        entityManager.flush();

        return deliveries.stream()
                .map(this::toClaimedDelivery)
                .toList();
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

        if (rows.isEmpty()) {
            return Optional.empty();
        }

        List<Delivery> deliveries = entityManager.createQuery("""
                SELECT d
                FROM Delivery d
                JOIN FETCH d.event
                JOIN FETCH d.endpoint
                WHERE d.id = :deliveryId
                """, Delivery.class)
                .setParameter("deliveryId", deliveryId)
                .getResultList();

        if (deliveries.isEmpty()) {
            return Optional.empty();
        }

        Delivery delivery = deliveries.get(0);
        delivery.markProcessing(timeService.now());
        entityManager.flush();

        return Optional.of(toClaimedDelivery(delivery));
    }

    private ClaimedDelivery toClaimedDelivery(Delivery delivery) {
        return new ClaimedDelivery(
                delivery.getId(),
                delivery.getEvent().getId(),
                delivery.getEvent().getEventType(),
                delivery.getEvent().getPayload().deepCopy(),
                delivery.getEvent().getCreatedAt(),
                delivery.getEndpoint().getId(),
                delivery.getEndpoint().getUrl(),
                delivery.getEndpoint().getTimeoutMs()
        );
    }
}
