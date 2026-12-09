
package com.hookflow.delivery.service;

import com.hookflow.common.time.TimeService;
import com.hookflow.delivery.dispatch.DeliveryDispatchPayload;
import com.hookflow.delivery.dispatch.DeliveryDispatchPort;
import com.hookflow.delivery.entity.Delivery;
import com.hookflow.delivery.repository.DeliveryRepository;
import com.hookflow.endpoint.entity.WebhookEndpoint;
import com.hookflow.endpoint.service.SubscriptionMatchingService;
import com.hookflow.event.entity.Event;

import lombok.RequiredArgsConstructor;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class DeliveryCreationService {

    private final SubscriptionMatchingService subscriptionMatchingService;
    private final DeliveryRepository deliveryRepository;
    private final DeliveryDispatchPort deliveryDispatchPort;
    private final TimeService timeService;

    @Transactional
    public int createDeliveries(Event event) {

        if (event == null) {
            throw new IllegalArgumentException(
                    "Event is required"
            );
        }

        List<WebhookEndpoint> endpoints =
                subscriptionMatchingService.findMatchingEndpoints(
                        event.getTenantId(),
                        event.getEventType()
                );

        if (endpoints.isEmpty()) {
            return 0;
        }

        var now = timeService.now();

        List<Delivery> deliveries = endpoints.stream()
                .map(endpoint -> new Delivery(
                        UUID.randomUUID(),
                        event,
                        endpoint,
                        now
                ))
                .toList();

        List<Delivery> savedDeliveries = deliveryRepository.saveAll(deliveries);

        List<DeliveryDispatchPayload> dispatchPayloads = savedDeliveries.stream()
                .map(delivery -> new DeliveryDispatchPayload(
                        delivery.getId(),
                        event.getId(),
                        event.getTenantId(),
                        event.getEventType(),
                        now
                ))
                .toList();

        deliveryDispatchPort.dispatch(dispatchPayloads);

        return savedDeliveries.size();
    }
}
