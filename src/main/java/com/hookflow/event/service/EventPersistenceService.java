package com.hookflow.event.service;

import com.hookflow.common.time.TimeService;
import com.hookflow.delivery.service.DeliveryCreationService;
import com.hookflow.event.entity.Event;
import com.hookflow.event.entity.EventStatus;
import com.hookflow.event.repository.EventRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;

import java.util.Optional;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class EventPersistenceService {

    private final EventRepository eventRepository;
    private final DeliveryCreationService deliveryCreationService;
    private final TimeService timeService;

    @Transactional
    public Event persistEventAndDeliveries(
            UUID tenantId,
            String normalizedEventType,
            JsonNode payload,
            String idempotencyKey,
            String requestHash
    ) {
        Event event = new Event(
                UUID.randomUUID(),
                tenantId,
                normalizedEventType,
                payload,
                EventStatus.ACCEPTED,
                idempotencyKey,
                requestHash,
                timeService.now()
        );

        Event savedEvent = eventRepository.saveAndFlush(event);
        deliveryCreationService.createDeliveries(savedEvent);
        return savedEvent;
    }

    @Transactional(readOnly = true)
    public Optional<Event> findExistingByIdempotencyKey(UUID tenantId, String idempotencyKey) {
        return eventRepository.findByTenantIdAndIdempotencyKey(tenantId, idempotencyKey);
    }
}
