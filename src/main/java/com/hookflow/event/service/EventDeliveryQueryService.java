
package com.hookflow.event.service;

import com.hookflow.event.dto.EventDeliveryResponse;
import com.hookflow.security.TenantPrincipal;

import java.util.List;
import java.util.UUID;

public interface EventDeliveryQueryService {

    List<EventDeliveryResponse> getDeliveriesForEvent(
            TenantPrincipal tenant,
            UUID eventId
    );
}
