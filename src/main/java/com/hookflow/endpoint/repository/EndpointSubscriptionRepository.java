
package com.hookflow.endpoint.repository;

import com.hookflow.endpoint.entity.EndpointSubscription;
import org.springframework.data.jpa.repository.JpaRepository;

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
}
