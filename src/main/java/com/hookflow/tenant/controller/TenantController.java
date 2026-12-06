
package com.hookflow.tenant.controller;

import com.hookflow.security.TenantPrincipal;
import com.hookflow.tenant.dto.TenantRegistrationRequest;
import com.hookflow.tenant.dto.TenantRegistrationResponse;
import com.hookflow.tenant.entity.Tenant;
import com.hookflow.tenant.service.TenantRegistrationService;
import com.hookflow.tenant.service.TenantService;

import jakarta.validation.Valid;

import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

@RestController
@RequestMapping("/api/v1/tenants")
public class TenantController {

    private final TenantRegistrationService registrationService;
    private final TenantService tenantService;

    public TenantController(
            TenantRegistrationService registrationService,
            TenantService tenantService
    ) {
        this.registrationService = registrationService;
        this.tenantService = tenantService;
    }

    @PostMapping("/register")
    @ResponseStatus(HttpStatus.CREATED)
    public TenantRegistrationResponse register(
            @Valid @RequestBody TenantRegistrationRequest request
    ) {
        return registrationService.register(request.name());
    }

    @GetMapping("/me")
    public Tenant getMyTenant(
            @AuthenticationPrincipal TenantPrincipal principal
    ) {
        return tenantService.getTenant(principal.tenantId());
    }

    @PostMapping("/me/deactivate")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deactivateMyTenant(
            @AuthenticationPrincipal TenantPrincipal principal
    ) {
        tenantService.deactivate(principal.tenantId());
    }
}
