package com.hookflow.event.service;

import com.hookflow.event.dto.PublishEventRequest;
import com.hookflow.event.dto.PublishEventResponse;
import com.hookflow.security.TenantPrincipal;

public interface EventPublishingService {

    PublishEventResponse publishEvent(
            TenantPrincipal tenant,
            PublishEventRequest request
    );
}