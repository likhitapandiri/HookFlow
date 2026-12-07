
package com.hookflow.endpoint.repository;

import com.hookflow.endpoint.entity.EndpointStatus;
import com.hookflow.endpoint.entity.EndpointSubscription;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.UUID;

public interface EndpointSubscriptionRepository
        extends JpaRepository<EndpointSubscription, UUID> {

    List<EndpointSubscription> findByEndpoint_Id(UUID endpointId);

    void deleteByEndpoint_IdAndEventType(
            UUID endpointId,
            String eventType
    );

    boolean existsByEndpoint_IdAndEventType(
            UUID endpointId,
            String eventType
    );

    @Query("""
            SELECT subscription
            FROM EndpointSubscription subscription
            JOIN FETCH subscription.endpoint endpoint
            WHERE endpoint.tenant.id = :tenantId
              AND endpoint.status = :status
              AND subscription.eventType = :eventType
            ORDER BY endpoint.createdAt ASC, endpoint.id ASC
            """)
    List<EndpointSubscription> findMatchingSubscriptions(
            @Param("tenantId") UUID tenantId,
            @Param("eventType") String eventType,
            @Param("status") EndpointStatus status
    );
}
