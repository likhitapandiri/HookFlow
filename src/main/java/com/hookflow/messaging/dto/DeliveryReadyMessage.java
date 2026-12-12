package com.hookflow.messaging.dto;

import java.util.UUID;

/**
 * Stable Kafka payload representing a delivery ready for processing.
 * The consumer treats PostgreSQL as the source of truth and loads the full
 * delivery, event, and endpoint state using {@code deliveryId}.
 */
public record DeliveryReadyMessage(
        UUID messageId,
        UUID deliveryId,
        UUID eventId,
        UUID tenantId,
        String eventType
) {
}
