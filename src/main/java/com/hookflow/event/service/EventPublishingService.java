package com.hookflow.event.service;

import com.hookflow.event.dto.PublishEventRequest;
import com.hookflow.event.dto.PublishEventResponse;
import com.hookflow.security.TenantPrincipal;

public interface EventPublishingService {

    default PublishEventResponse publishEvent(
            TenantPrincipal tenant,
            PublishEventRequest request
    ) {
        return publishEvent(tenant, request, null);
    }

    PublishEventResponse publishEvent(
            TenantPrincipal tenant,
            PublishEventRequest request,
            String idempotencyKey
    );
}
