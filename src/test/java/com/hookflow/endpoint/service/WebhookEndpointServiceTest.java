package com.hookflow.endpoint.service;

import com.hookflow.common.exception.ResourceNotFoundException;
import com.hookflow.common.time.TimeService;
import com.hookflow.endpoint.dto.CreateEndpointRequest;
import com.hookflow.endpoint.dto.CreateEndpointResponse;
import com.hookflow.endpoint.entity.EndpointSubscription;
import com.hookflow.endpoint.entity.WebhookEndpoint;
import com.hookflow.endpoint.repository.EndpointSubscriptionRepository;
import com.hookflow.endpoint.repository.WebhookEndpointRepository;
import com.hookflow.security.SecretEncryptionService;
import com.hookflow.tenant.entity.Tenant;
import com.hookflow.tenant.repository.TenantRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class WebhookEndpointServiceTest {

    @Mock
    private WebhookEndpointRepository endpointRepository;
    @Mock
    private EndpointSubscriptionRepository subscriptionRepository;
    @Mock
    private TenantRepository tenantRepository;
    @Mock
    private SigningSecretGenerator secretGenerator;
    @Mock
    private SecretEncryptionService encryptionService;
    @Mock
    private TimeService timeService;

    private WebhookEndpointService service;
    private final Instant now = Instant.parse("2026-12-08T10:00:00Z");

    @BeforeEach
    void setUp() {
        service = new WebhookEndpointService(
                endpointRepository,
                subscriptionRepository,
                tenantRepository,
                secretGenerator,
                encryptionService,
                timeService
        );
    }

    @Test
    void createEncryptsSigningSecretAndDeduplicatesSubscriptions() {
        UUID tenantId = UUID.randomUUID();
        Tenant tenant = new Tenant("Acme", now);
        ReflectionTestUtils.setField(tenant, "id", tenantId);

        when(tenantRepository.findById(tenantId)).thenReturn(Optional.of(tenant));
        when(secretGenerator.generate()).thenReturn("whsec_plain_secret");
        when(encryptionService.encrypt("whsec_plain_secret")).thenReturn("encrypted_secret");
        when(timeService.now()).thenReturn(now);
        when(endpointRepository.save(any(WebhookEndpoint.class))).thenAnswer(inv -> {
            WebhookEndpoint saved = inv.getArgument(0);
            ReflectionTestUtils.setField(saved, "id", UUID.randomUUID());
            return saved;
        });

        CreateEndpointRequest request = new CreateEndpointRequest(
                "https://receiver.example.com/webhooks",
                "Payments",
                null,
                List.of(" Payment.Success ", "payment.success", "order.created")
        );

        CreateEndpointResponse response = service.create(tenantId, request);

        assertThat(response.signingSecret()).isEqualTo("whsec_plain_secret");
        assertThat(response.endpoint().timeoutMs()).isEqualTo(5000);
        assertThat(response.endpoint().eventTypes())
                .containsExactly("payment.success", "order.created");

        ArgumentCaptor<EndpointSubscription> subCaptor =
                ArgumentCaptor.forClass(EndpointSubscription.class);
        verify(subscriptionRepository, times(2)).save(subCaptor.capture());
        assertThat(subCaptor.getAllValues())
                .extracting(EndpointSubscription::getEventType)
                .containsExactly("payment.success", "order.created");
    }

    @Test
    void deactivateThrowsNotFoundWhenEndpointBelongsToAnotherTenant() {
        UUID tenantId = UUID.randomUUID();
        UUID endpointId = UUID.randomUUID();
        when(endpointRepository.findByIdAndTenant_Id(endpointId, tenantId))
                .thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.deactivate(tenantId, endpointId))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessage("Endpoint not found");
    }

    @Test
    void rotateSigningSecretEncryptsAndReturnsNewSecret() {
        UUID tenantId = UUID.randomUUID();
        UUID endpointId = UUID.randomUUID();
        Tenant tenant = new Tenant("Acme", now);
        WebhookEndpoint endpoint = new WebhookEndpoint(
                tenant,
                "https://receiver.example.com/webhooks",
                null,
                5000,
                "old_encrypted",
                now
        );

        when(endpointRepository.findByIdAndTenant_Id(endpointId, tenantId))
                .thenReturn(Optional.of(endpoint));
        when(secretGenerator.generate()).thenReturn("whsec_new_secret");
        when(encryptionService.encrypt("whsec_new_secret")).thenReturn("new_encrypted");
        when(timeService.now()).thenReturn(now.plusSeconds(60));

        String rotated = service.rotateSigningSecret(tenantId, endpointId);

        assertThat(rotated).isEqualTo("whsec_new_secret");
        assertThat(endpoint.getUpdatedAt()).isEqualTo(now.plusSeconds(60));
    }

    @Test
    void addSubscriptionUsesAtomicInsertIfAbsent() {
        UUID tenantId = UUID.randomUUID();
        UUID endpointId = UUID.randomUUID();
        Tenant tenant = new Tenant("Acme", now);
        WebhookEndpoint endpoint = new WebhookEndpoint(
                tenant,
                "https://receiver.example.com/webhooks",
                null,
                5000,
                "encrypted",
                now
        );

        when(endpointRepository.findByIdAndTenant_Id(endpointId, tenantId))
                .thenReturn(Optional.of(endpoint));
        when(timeService.now()).thenReturn(now);

        service.addSubscription(tenantId, endpointId, " Payment.Refunded ");

        verify(subscriptionRepository).insertIfAbsent(
                any(UUID.class),
                eq(endpointId),
                eq("payment.refunded"),
                eq(now)
        );
    }
}
