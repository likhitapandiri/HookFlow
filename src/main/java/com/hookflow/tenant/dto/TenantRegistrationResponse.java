
package com.hookflow.tenant.dto;

import java.util.UUID;

public record TenantRegistrationResponse(
        UUID tenantId,
        String tenantName,
        String apiKey
) {}

