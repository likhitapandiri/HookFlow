package com.hookflow.event.controller;

import com.hookflow.event.dto.PublishEventRequest;
import com.hookflow.event.dto.PublishEventResponse;
import com.hookflow.event.service.EventPublishingService;
import com.hookflow.security.TenantPrincipal;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/events")
@RequiredArgsConstructor
public class EventController {

    private final EventPublishingService eventPublishingService;

    @PostMapping
    public ResponseEntity<PublishEventResponse> publishEvent(
            @AuthenticationPrincipal TenantPrincipal tenant,
            @Valid @RequestBody PublishEventRequest request) {

        PublishEventResponse response =
                eventPublishingService.publishEvent(tenant, request);

        return ResponseEntity
                .status(HttpStatus.ACCEPTED)
                .body(response);
    }
}