
package com.hookflow.endpoint.service;

import com.hookflow.common.exception.ResourceNotFoundException;
import com.hookflow.common.time.TimeService;
import com.hookflow.endpoint.dto.*;
import com.hookflow.endpoint.entity.*;
import com.hookflow.endpoint.repository.*;
import com.hookflow.security.SecretEncryptionService;
import com.hookflow.tenant.entity.Tenant;
import com.hookflow.tenant.repository.TenantRepository;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;

@Service
public class WebhookEndpointService {

    private final WebhookEndpointRepository endpointRepository;
    private final EndpointSubscriptionRepository subscriptionRepository;
    private final TenantRepository tenantRepository;
    private final SigningSecretGenerator secretGenerator;
    private final SecretEncryptionService encryptionService;
    private final TimeService timeService;

    public WebhookEndpointService(
            WebhookEndpointRepository endpointRepository,
            EndpointSubscriptionRepository subscriptionRepository,
            TenantRepository tenantRepository,
            SigningSecretGenerator secretGenerator,
            SecretEncryptionService encryptionService,
            TimeService timeService
    ) {
        this.endpointRepository = endpointRepository;
        this.subscriptionRepository = subscriptionRepository;
        this.tenantRepository = tenantRepository;
        this.secretGenerator = secretGenerator;
        this.encryptionService = encryptionService;
        this.timeService = timeService;
    }

    @Transactional
    public CreateEndpointResponse create(
            UUID tenantId,
            CreateEndpointRequest request
    ) {
        Tenant tenant = tenantRepository.findById(tenantId)
                .orElseThrow(() ->
                        new ResourceNotFoundException("Tenant not found")
                );

        String signingSecret = secretGenerator.generate();

        String encryptedSecret =
                encryptionService.encrypt(signingSecret);

        var now = timeService.now();

        WebhookEndpoint endpoint = new WebhookEndpoint(
                tenant,
                request.url(),
                request.description(),
                request.timeoutMs() == null ? 5000 : request.timeoutMs(),
                encryptedSecret,
                now
        );

        endpoint = endpointRepository.save(endpoint);

        List<String> eventTypes = normalizeEventTypes(
                request.eventTypes()
        );

        for (String eventType : eventTypes) {
            subscriptionRepository.save(
                    new EndpointSubscription(
                            endpoint,
                            eventType,
                            now
                    )
            );
        }

        EndpointResponse response = toResponse(
                endpoint,
                eventTypes
        );

        return new CreateEndpointResponse(
                response,
                signingSecret
        );
    }

    @Transactional(readOnly = true)
    public List<EndpointResponse> list(UUID tenantId) {
        return endpointRepository
                .findAllByTenant_IdOrderByCreatedAtDesc(tenantId)
                .stream()
                .map(endpoint -> toResponse(
                        endpoint,
                        subscriptionRepository
                                .findByEndpoint_Id(endpoint.getId())
                                .stream()
                                .map(EndpointSubscription::getEventType)
                                .toList()
                ))
                .toList();
    }

    @Transactional
    public EndpointResponse update(
            UUID tenantId,
            UUID endpointId,
            UpdateEndpointRequest request
    ) {
        WebhookEndpoint endpoint = getOwnedEndpoint(
                tenantId,
                endpointId
        );

        endpoint.updateConfiguration(
                request.url(),
                request.description(),
                request.timeoutMs() == null
                        ? endpoint.getTimeoutMs()
                        : request.timeoutMs(),
                timeService.now()
        );

        return toResponse(
                endpoint,
                getEventTypes(endpointId)
        );
    }

    @Transactional
    public void deactivate(UUID tenantId, UUID endpointId) {
        WebhookEndpoint endpoint = getOwnedEndpoint(
                tenantId,
                endpointId
        );

        endpoint.deactivate(timeService.now());
    }

    @Transactional
    public void addSubscription(
            UUID tenantId,
            UUID endpointId,
            String eventType
    ) {
        WebhookEndpoint endpoint = getOwnedEndpoint(
                tenantId,
                endpointId
        );

        String normalized = normalizeEventType(eventType);

        if (subscriptionRepository.existsByEndpoint_IdAndEventType(
                endpointId,
                normalized
        )) {
            return;
        }

        subscriptionRepository.save(
                new EndpointSubscription(
                        endpoint,
                        normalized,
                        timeService.now()
                )
        );
    }

    @Transactional
    public void removeSubscription(
            UUID tenantId,
            UUID endpointId,
            String eventType
    ) {
        getOwnedEndpoint(tenantId, endpointId);

        subscriptionRepository.deleteByEndpoint_IdAndEventType(
                endpointId,
                normalizeEventType(eventType)
        );
    }

    private WebhookEndpoint getOwnedEndpoint(
            UUID tenantId,
            UUID endpointId
    ) {
        return endpointRepository
                .findByIdAndTenant_Id(endpointId, tenantId)
                .orElseThrow(() ->
                        new ResourceNotFoundException("Endpoint not found")
                );
    }

    private List<String> getEventTypes(UUID endpointId) {
        return subscriptionRepository
                .findByEndpoint_Id(endpointId)
                .stream()
                .map(EndpointSubscription::getEventType)
                .toList();
    }

    private List<String> normalizeEventTypes(List<String> eventTypes) {
        return eventTypes.stream()
                .map(this::normalizeEventType)
                .distinct()
                .toList();
    }

    private String normalizeEventType(String eventType) {
        String normalized = eventType.trim().toLowerCase(
                java.util.Locale.ROOT
        );

        if (!normalized.matches("[a-z0-9_-]+(\\.[a-z0-9_-]+)*")) {
            throw new IllegalArgumentException(
                    "Invalid event type: " + eventType
            );
        }

        if (normalized.length() > 120) {
            throw new IllegalArgumentException(
                    "Event type is too long"
            );
        }

        return normalized;
    }

    private EndpointResponse toResponse(
            WebhookEndpoint endpoint,
            List<String> eventTypes
    ) {
        return new EndpointResponse(
                endpoint.getId(),
                endpoint.getUrl(),
                endpoint.getDescription(),
                endpoint.getStatus(),
                endpoint.getTimeoutMs(),
                eventTypes,
                endpoint.getCreatedAt(),
                endpoint.getUpdatedAt()
        );
    }

    @Transactional
    public String rotateSigningSecret(
            UUID tenantId,
            UUID endpointId
    ) {
        WebhookEndpoint endpoint = getOwnedEndpoint(
                tenantId,
                endpointId
        );

        String newSecret = secretGenerator.generate();

        String encryptedSecret =
                encryptionService.encrypt(newSecret);

        endpoint.rotateSigningSecret(
                encryptedSecret,
                timeService.now()
        );

        return newSecret;
    }
}
