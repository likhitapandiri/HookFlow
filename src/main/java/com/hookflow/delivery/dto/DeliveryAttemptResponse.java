package com.hookflow.delivery.dto;

import com.hookflow.delivery.entity.DeliveryAttemptStatus;

import java.time.Instant;
import java.util.UUID;

public record DeliveryAttemptResponse(
        UUID id,
        int attemptNumber,
        DeliveryAttemptStatus status,
        Instant startedAt,
        Instant completedAt,
        Integer responseStatus,
        String responseBody,
        String errorMessage
) {
}