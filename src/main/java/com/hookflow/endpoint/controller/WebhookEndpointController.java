
package com.hookflow.endpoint.controller;

import com.hookflow.endpoint.dto.*;
import com.hookflow.endpoint.service.WebhookEndpointService;
import com.hookflow.security.TenantPrincipal;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/endpoints")
@Validated
public class WebhookEndpointController {

    private final WebhookEndpointService endpointService;

    public WebhookEndpointController(
            WebhookEndpointService endpointService
    ) {
        this.endpointService = endpointService;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public CreateEndpointResponse create(
            @AuthenticationPrincipal TenantPrincipal principal,
            @Valid @RequestBody CreateEndpointRequest request
    ) {
        return endpointService.create(
                principal.tenantId(),
                request
        );
    }

    @GetMapping
    public List<EndpointResponse> list(
            @AuthenticationPrincipal TenantPrincipal principal
    ) {
        return endpointService.list(principal.tenantId());
    }

    @PutMapping("/{endpointId}")
    public EndpointResponse update(
            @AuthenticationPrincipal TenantPrincipal principal,
            @PathVariable UUID endpointId,
            @Valid @RequestBody UpdateEndpointRequest request
    ) {
        return endpointService.update(
                principal.tenantId(),
                endpointId,
                request
        );
    }

    @PostMapping("/{endpointId}/deactivate")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deactivate(
            @AuthenticationPrincipal TenantPrincipal principal,
            @PathVariable UUID endpointId
    ) {
        endpointService.deactivate(
                principal.tenantId(),
                endpointId
        );
    }

    public record SubscriptionRequest(
            @NotBlank
            @Size(max = 120)
            String eventType
    ) {}

    @PostMapping("/{endpointId}/subscriptions")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void addSubscription(
            @AuthenticationPrincipal TenantPrincipal principal,
            @PathVariable UUID endpointId,
            @Valid @RequestBody SubscriptionRequest request
    ) {
        endpointService.addSubscription(
                principal.tenantId(),
                endpointId,
                request.eventType()
        );
    }

    @DeleteMapping("/{endpointId}/subscriptions/{eventType}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void removeSubscription(
            @AuthenticationPrincipal TenantPrincipal principal,
            @PathVariable UUID endpointId,
            @PathVariable String eventType
    ) {
        endpointService.removeSubscription(
                principal.tenantId(),
                endpointId,
                eventType
        );
    }

    @PostMapping("/{endpointId}/signing-secret/rotate")
    public SigningSecretResponse rotateSigningSecret(
            @AuthenticationPrincipal TenantPrincipal principal,
            @PathVariable UUID endpointId
    ) {
        String secret = endpointService.rotateSigningSecret(
                principal.tenantId(),
                endpointId
        );

        return new SigningSecretResponse(secret);
    }

    public record SigningSecretResponse(String signingSecret) {}
}
