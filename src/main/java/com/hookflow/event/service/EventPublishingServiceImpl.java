
package com.hookflow.event.service;

import com.hookflow.common.time.TimeService;
import com.hookflow.delivery.service.DeliveryCreationService;
import com.hookflow.event.dto.PublishEventRequest;
import com.hookflow.event.dto.PublishEventResponse;
import com.hookflow.event.entity.Event;
import com.hookflow.event.entity.EventStatus;
import com.hookflow.event.repository.EventRepository;
import com.hookflow.security.TenantPrincipal;

import lombok.RequiredArgsConstructor;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Locale;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class EventPublishingServiceImpl
        implements EventPublishingService {

    private final EventRepository eventRepository;
    private final TimeService timeService;
    private final DeliveryCreationService deliveryCreationService;

    @Override
    @Transactional
    public PublishEventResponse publishEvent(
            TenantPrincipal tenant,
            PublishEventRequest request
    ) {

        if (tenant == null || tenant.tenantId() == null) {
            throw new IllegalArgumentException(
                    "Authenticated tenant is required"
            );
        }

        if (request == null) {
            throw new IllegalArgumentException(
                    "Event request is required"
            );
        }

        if (request.payload() == null ||
                !request.payload().isObject()) {

            throw new IllegalArgumentException(
                    "Payload must be a JSON object"
            );
        }

        UUID eventId = UUID.randomUUID();

        Event event = new Event(
                eventId,
                tenant.tenantId(),
                request.eventType().toLowerCase(Locale.ROOT),
                request.payload(),
                EventStatus.ACCEPTED,
                timeService.now()
        );

        Event savedEvent = eventRepository.save(event);

        deliveryCreationService.createDeliveries(savedEvent);

        return new PublishEventResponse(
                savedEvent.getId(),
                savedEvent.getEventType(),
                savedEvent.getStatus().name(),
                savedEvent.getCreatedAt()
        );
    }
}
