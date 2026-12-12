package com.hookflow.delivery.dto;

import tools.jackson.databind.JsonNode;

import java.time.Instant;
import java.util.UUID;

public record ClaimedDelivery(
        UUID deliveryId,
        UUID eventId,
        String eventType,
        JsonNode payload,
        Instant eventCreatedAt,
        UUID endpointId,
        String endpointUrl,
        int timeoutMs,
        UUID leaseToken
) {
    public ClaimedDelivery(
            UUID deliveryId,
            UUID eventId,
            String eventType,
            JsonNode payload,
            Instant eventCreatedAt,
            UUID endpointId,
            String endpointUrl,
            int timeoutMs
    ) {
        this(
                deliveryId,
                eventId,
                eventType,
                payload,
                eventCreatedAt,
                endpointId,
                endpointUrl,
                timeoutMs,
                UUID.randomUUID()
        );
    }
}
