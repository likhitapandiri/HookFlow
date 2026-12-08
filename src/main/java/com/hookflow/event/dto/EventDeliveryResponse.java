
package com.hookflow.event.dto;

import java.time.Instant;
import java.util.UUID;

public record EventDeliveryResponse(
        UUID deliveryId,
        UUID endpointId,
        String status,
        int attemptCount,
        Instant createdAt,
        Instant processedAt
) {}
