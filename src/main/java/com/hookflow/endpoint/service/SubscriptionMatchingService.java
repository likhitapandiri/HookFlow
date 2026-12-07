package com.hookflow.endpoint.service;

import com.hookflow.endpoint.entity.EndpointStatus;
import com.hookflow.endpoint.entity.EndpointSubscription;
import com.hookflow.endpoint.entity.WebhookEndpoint;
import com.hookflow.endpoint.repository.EndpointSubscriptionRepository;

import lombok.RequiredArgsConstructor;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Locale;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class SubscriptionMatchingService {

    private final EndpointSubscriptionRepository
            endpointSubscriptionRepository;

    @Transactional(readOnly = true)
    public List<WebhookEndpoint> findMatchingEndpoints(
            UUID tenantId,
            String eventType
    ) {

        if (tenantId == null) {
            throw new IllegalArgumentException(
                    "Tenant ID is required"
            );
        }

        if (eventType == null || eventType.isBlank()) {
            throw new IllegalArgumentException(
                    "Event type is required"
            );
        }

        String normalizedEventType =
                eventType.toLowerCase(Locale.ROOT);

        List<EndpointSubscription> subscriptions =
                endpointSubscriptionRepository.findMatchingSubscriptions(
                        tenantId,
                        normalizedEventType,
                        EndpointStatus.ACTIVE
                );

        return subscriptions.stream()
                .map(EndpointSubscription::getEndpoint)
                .toList();
    }
}