
package com.hookflow.delivery.repository;

import com.hookflow.delivery.entity.Delivery;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface DeliveryRepository
        extends JpaRepository<Delivery, UUID> {

    @Query("""
            SELECT d
            FROM Delivery d
            JOIN FETCH d.event
            JOIN FETCH d.endpoint
            WHERE d.id = :deliveryId
            """)
    Optional<Delivery> findByIdWithEventAndEndpoint(
            @Param("deliveryId") UUID deliveryId
    );


        @Lock(LockModeType.PESSIMISTIC_WRITE)
        @Query("""
        SELECT d
        FROM Delivery d
        WHERE d.id = :id
        """)
        Optional<Delivery> findByIdForUpdate(
                @Param("id") UUID id
        );

        boolean existsByIdAndEvent_TenantId(
                UUID id,
                UUID tenantId
        );


    @Query("""
        SELECT d
        FROM Delivery d
        JOIN FETCH d.endpoint
        WHERE d.event.id = :eventId
          AND d.event.tenantId = :tenantId
        ORDER BY d.createdAt ASC
        """)
    List<Delivery> findAllByEventIdAndTenantId(
            @Param("eventId") UUID eventId,
            @Param("tenantId") UUID tenantId
    );

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("""
        UPDATE Delivery d
        SET d.status = com.hookflow.delivery.entity.DeliveryStatus.PROCESSING,
            d.claimedAt = :now,
            d.claimedBy = :workerId,
            d.leaseToken = :leaseToken,
            d.leaseExpiresAt = :leaseExpiresAt,
            d.nextAttemptAt = null,
            d.lastError = null,
            d.version = d.version + 1
        WHERE d.id = :deliveryId
          AND d.status = com.hookflow.delivery.entity.DeliveryStatus.PENDING
          AND (d.nextAttemptAt IS NULL OR d.nextAttemptAt <= :now)
          AND d.version = :expectedVersion
        """)
    int atomicClaimPendingDelivery(
            @Param("deliveryId") UUID deliveryId,
            @Param("expectedVersion") long expectedVersion,
            @Param("leaseToken") UUID leaseToken,
            @Param("workerId") String workerId,
            @Param("now") Instant now,
            @Param("leaseExpiresAt") Instant leaseExpiresAt
    );

}
