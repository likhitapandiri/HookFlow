
package com.hookflow.endpoint.repository;

import com.hookflow.endpoint.entity.EndpointStatus;
import com.hookflow.endpoint.entity.EndpointSubscription;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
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

    @Modifying
    @Query(
            value = """
                    INSERT INTO endpoint_subscriptions (id, endpoint_id, event_type, created_at)
                    VALUES (:id, :endpointId, :eventType, :createdAt)
                    ON CONFLICT (endpoint_id, event_type) DO NOTHING
                    """,
            nativeQuery = true
    )
    int insertIfAbsent(
            @Param("id") UUID id,
            @Param("endpointId") UUID endpointId,
            @Param("eventType") String eventType,
            @Param("createdAt") Instant createdAt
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
