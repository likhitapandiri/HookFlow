package com.hookflow.delivery.controller;

import com.hookflow.delivery.dto.DeliveryAttemptResponse;
import com.hookflow.delivery.service.DeliveryHistoryService;
import com.hookflow.security.TenantPrincipal;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/deliveries")
public class DeliveryController {

    private final DeliveryHistoryService deliveryHistoryService;

    public DeliveryController(
            DeliveryHistoryService deliveryHistoryService
    ) {
        this.deliveryHistoryService = deliveryHistoryService;
    }

    @GetMapping("/{deliveryId}/attempts")
    public List<DeliveryAttemptResponse> getDeliveryAttempts(
            @PathVariable UUID deliveryId,
            @AuthenticationPrincipal TenantPrincipal tenant
    ) {
        return deliveryHistoryService.getHistory(
                deliveryId,
                tenant.tenantId()
        );
    }
}