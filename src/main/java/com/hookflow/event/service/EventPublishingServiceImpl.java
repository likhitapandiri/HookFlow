package com.hookflow.event.service;

import com.hookflow.event.dto.PublishEventRequest;
import com.hookflow.event.dto.PublishEventResponse;
import com.hookflow.event.entity.Event;
import com.hookflow.security.TenantPrincipal;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;

import java.util.Locale;
import java.util.Optional;

@Service
@RequiredArgsConstructor
public class EventPublishingServiceImpl implements EventPublishingService {

    private final EventIdempotencyService idempotencyService;
    private final EventPersistenceService persistenceService;

    @Override
    public PublishEventResponse publishEvent(
            TenantPrincipal tenant,
            PublishEventRequest request,
            String rawIdempotencyKey
    ) {
        if (tenant == null || tenant.tenantId() == null) {
            throw new IllegalArgumentException("Authenticated tenant is required");
        }
        if (request == null) {
            throw new IllegalArgumentException("Event request is required");
        }
        if (request.payload() == null || !request.payload().isObject()) {
            throw new IllegalArgumentException("Payload must be a JSON object");
        }

        String normalizedEventType = request.eventType().toLowerCase(Locale.ROOT);
        String idempotencyKey = idempotencyService.normalizeKey(rawIdempotencyKey);

        if (idempotencyKey == null) {
            Event saved = persistenceService.persistEventAndDeliveries(
                    tenant.tenantId(),
                    normalizedEventType,
                    request.payload(),
                    null,
                    null
            );
            return toResponse(saved, false);
        }

        String requestHash = idempotencyService.computeRequestHash(
                normalizedEventType,
                request.payload()
        );

        Optional<Event> existing = persistenceService.findExistingByIdempotencyKey(
                tenant.tenantId(),
                idempotencyKey
        );
        if (existing.isPresent()) {
            idempotencyService.validateMatchingRequest(existing.get(), requestHash);
            return toResponse(existing.get(), true);
        }

        try {
            Event saved = persistenceService.persistEventAndDeliveries(
                    tenant.tenantId(),
                    normalizedEventType,
                    request.payload(),
                    idempotencyKey,
                    requestHash
            );
            return toResponse(saved, false);
        } catch (DataIntegrityViolationException exception) {
            Event winner = persistenceService
                    .findExistingByIdempotencyKey(tenant.tenantId(), idempotencyKey)
                    .orElseThrow(() -> exception);
            idempotencyService.validateMatchingRequest(winner, requestHash);
            return toResponse(winner, true);
        }
    }

    private PublishEventResponse toResponse(Event event, boolean duplicate) {
        return new PublishEventResponse(
                event.getId(),
                event.getEventType(),
                event.getStatus().name(),
                event.getCreatedAt(),
                duplicate
        );
    }
}
