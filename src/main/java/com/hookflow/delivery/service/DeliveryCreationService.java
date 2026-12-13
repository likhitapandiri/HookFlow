
package com.hookflow.delivery.service;

import com.hookflow.common.time.TimeService;
import com.hookflow.delivery.dispatch.DeliveryDispatchPayload;
import com.hookflow.delivery.dispatch.DeliveryDispatchPort;
import com.hookflow.delivery.entity.Delivery;
import com.hookflow.delivery.repository.DeliveryRepository;
import com.hookflow.delivery.retry.RetryProperties;
import com.hookflow.endpoint.entity.WebhookEndpoint;
import com.hookflow.endpoint.service.SubscriptionMatchingService;
import com.hookflow.event.entity.Event;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;

@Service
public class DeliveryCreationService {

    private final SubscriptionMatchingService subscriptionMatchingService;
    private final DeliveryRepository deliveryRepository;
    private final DeliveryDispatchPort deliveryDispatchPort;
    private final TimeService timeService;
    private final RetryProperties retryProperties;

    public DeliveryCreationService(
            SubscriptionMatchingService subscriptionMatchingService,
            DeliveryRepository deliveryRepository,
            DeliveryDispatchPort deliveryDispatchPort,
            TimeService timeService
    ) {
        this(
                subscriptionMatchingService,
                deliveryRepository,
                deliveryDispatchPort,
                timeService,
                RetryProperties.defaults()
        );
    }

    @Autowired
    public DeliveryCreationService(
            SubscriptionMatchingService subscriptionMatchingService,
            DeliveryRepository deliveryRepository,
            DeliveryDispatchPort deliveryDispatchPort,
            TimeService timeService,
            RetryProperties retryProperties
    ) {
        this.subscriptionMatchingService = subscriptionMatchingService;
        this.deliveryRepository = deliveryRepository;
        this.deliveryDispatchPort = deliveryDispatchPort;
        this.timeService = timeService;
        this.retryProperties = retryProperties == null ? RetryProperties.defaults() : retryProperties;
    }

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
        int maxAttempts = retryProperties.maxAttempts();

        List<Delivery> deliveries = endpoints.stream()
                .map(endpoint -> new Delivery(
                        UUID.randomUUID(),
                        event,
                        endpoint,
                        maxAttempts,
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
