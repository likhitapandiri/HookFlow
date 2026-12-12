package com.hookflow.event.dto;

import java.time.Instant;
import java.util.UUID;

public record PublishEventResponse(
        UUID eventId,
        String eventType,
        String status,
        Instant createdAt,
        boolean duplicate
) {
    public PublishEventResponse(
            UUID eventId,
            String eventType,
            String status,
            Instant createdAt
    ) {
        this(eventId, eventType, status, createdAt, false);
    }
}
