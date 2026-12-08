
package com.hookflow.delivery.repository;

import com.hookflow.delivery.entity.Delivery;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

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

}
