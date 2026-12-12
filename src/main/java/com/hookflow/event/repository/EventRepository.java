package com.hookflow.event.repository;

import com.hookflow.event.entity.Event;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface EventRepository extends JpaRepository<Event, UUID> {

    Optional<Event> findByIdAndTenantId(
            UUID eventId,
            UUID tenantId
    );

    Optional<Event> findByTenantIdAndIdempotencyKey(
            UUID tenantId,
            String idempotencyKey
    );

    List<Event> findAllByTenantIdOrderByCreatedAtDesc(
            UUID tenantId
    );
}
