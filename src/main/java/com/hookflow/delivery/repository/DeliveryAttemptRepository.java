package com.hookflow.delivery.repository;

import com.hookflow.delivery.entity.DeliveryAttempt;
import com.hookflow.delivery.entity.DeliveryAttemptStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.UUID;

public interface DeliveryAttemptRepository
        extends JpaRepository<DeliveryAttempt, UUID> {

    @Query("""
        SELECT a
        FROM DeliveryAttempt a
        JOIN a.delivery d
        JOIN d.event e
        WHERE d.id = :deliveryId
          AND e.tenantId = :tenantId
        ORDER BY a.attemptNumber DESC
        """)
    List<DeliveryAttempt> findHistoryForTenant(
            @Param("deliveryId") UUID deliveryId,
            @Param("tenantId") UUID tenantId
    );

    List<DeliveryAttempt> findByDelivery_IdAndStatus(
            UUID deliveryId,
            DeliveryAttemptStatus status
    );
}