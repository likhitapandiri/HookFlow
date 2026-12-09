package com.hookflow.outbox.dto;

import tools.jackson.databind.JsonNode;

import java.util.UUID;

public record ClaimedOutboxEvent(
        UUID id,
        UUID deliveryId,
        String eventType,
        JsonNode payload,
        UUID leaseToken,
        int publishAttempts
) {
}
