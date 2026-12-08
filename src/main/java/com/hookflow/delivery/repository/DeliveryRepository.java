
package com.hookflow.delivery.repository;

import com.hookflow.delivery.entity.Delivery;
import org.springframework.data.jpa.repository.JpaRepository;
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
}
