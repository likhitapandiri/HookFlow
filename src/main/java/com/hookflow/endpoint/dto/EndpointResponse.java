
package com.hookflow.endpoint.dto;

import com.hookflow.endpoint.entity.EndpointStatus;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record EndpointResponse(
        UUID id,
        String url,
        String description,
        EndpointStatus status,
        int timeoutMs,
        List<String> eventTypes,
        Instant createdAt,
        Instant updatedAt
) {}
