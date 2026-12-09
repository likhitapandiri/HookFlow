package com.hookflow.delivery.dispatch;

import java.time.Instant;
import java.util.UUID;

/**
 * Immutable dispatch contract representing a newly created delivery that is ready
 * for asynchronous processing.
 */
public record DeliveryDispatchPayload(
        UUID deliveryId,
        UUID eventId,
        UUID tenantId,
        String eventType,
        Instant createdAt
) {
}
