
package com.hookflow.security;

import java.util.UUID;

public record TenantPrincipal(
        UUID tenantId,
        String tenantName
) {}
