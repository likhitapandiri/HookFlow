
package com.hookflow.event.service;

import com.hookflow.delivery.entity.Delivery;
import com.hookflow.delivery.repository.DeliveryRepository;
import com.hookflow.event.dto.EventDeliveryResponse;
import com.hookflow.event.repository.EventRepository;
import com.hookflow.security.TenantPrincipal;

import lombok.RequiredArgsConstructor;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class EventDeliveryQueryServiceImpl
        implements EventDeliveryQueryService {

    private final EventRepository eventRepository;
    private final DeliveryRepository deliveryRepository;

    @Override
    @Transactional(readOnly = true)
    public List<EventDeliveryResponse> getDeliveriesForEvent(
            TenantPrincipal tenant,
            UUID eventId
    ) {

        if (tenant == null || tenant.tenantId() == null) {
            throw new ResponseStatusException(
                    HttpStatus.UNAUTHORIZED,
                    "Authenticated tenant is required"
            );
        }

        // First verify that this event belongs to the tenant.
        eventRepository.findByIdAndTenantId(
                eventId,
                tenant.tenantId()
        ).orElseThrow(() -> new ResponseStatusException(
                HttpStatus.NOT_FOUND,
                "Event not found"
        ));

        // Retrieve deliveries belonging to this event and tenant.
        List<Delivery> deliveries =
                deliveryRepository.findAllByEventIdAndTenantId(
                        eventId,
                        tenant.tenantId()
                );

        return deliveries.stream()
                .map(delivery -> new EventDeliveryResponse(
                        delivery.getId(),
                        delivery.getEndpoint().getId(),
                        delivery.getStatus().name(),
                        delivery.getAttemptCount(),
                        delivery.getCreatedAt(),
                        delivery.getProcessedAt()
                ))
                .toList();
    }
}
