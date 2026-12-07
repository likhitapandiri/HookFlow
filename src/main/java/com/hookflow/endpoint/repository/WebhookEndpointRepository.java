
package com.hookflow.endpoint.repository;

import com.hookflow.endpoint.entity.WebhookEndpoint;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface WebhookEndpointRepository
        extends JpaRepository<WebhookEndpoint, UUID> {

    Optional<WebhookEndpoint> findByIdAndTenant_Id(
            UUID endpointId,
            UUID tenantId
    );

    List<WebhookEndpoint> findAllByTenant_IdOrderByCreatedAtDesc(
            UUID tenantId
    );
}

