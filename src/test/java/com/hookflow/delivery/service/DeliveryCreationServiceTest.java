package com.hookflow.delivery.service;

import com.hookflow.common.time.TimeService;
import com.hookflow.delivery.dispatch.DeliveryDispatchPayload;
import com.hookflow.delivery.dispatch.DeliveryDispatchPort;
import com.hookflow.delivery.entity.Delivery;
import com.hookflow.delivery.entity.DeliveryStatus;
import com.hookflow.delivery.repository.DeliveryRepository;
import com.hookflow.endpoint.entity.WebhookEndpoint;
import com.hookflow.endpoint.service.SubscriptionMatchingService;
import com.hookflow.event.entity.Event;
import com.hookflow.event.entity.EventStatus;
import com.hookflow.tenant.entity.Tenant;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class DeliveryCreationServiceTest {

    @Mock
    private SubscriptionMatchingService subscriptionMatchingService;
    @Mock
    private DeliveryRepository deliveryRepository;
    @Mock
    private DeliveryDispatchPort deliveryDispatchPort;
    @Mock
    private TimeService timeService;

    private DeliveryCreationService service;
    private final ObjectMapper objectMapper = new ObjectMapper();

    @BeforeEach
    void setUp() {
        service = new DeliveryCreationService(
                subscriptionMatchingService,
                deliveryRepository,
                deliveryDispatchPort,
                timeService
        );
    }

    @Test
    void createsOnePendingDeliveryPerMatchingEndpoint() {
        Instant now = Instant.parse("2026-12-08T10:00:00Z");
        UUID tenantId = UUID.randomUUID();
        Tenant tenant = new Tenant("Acme", now);
        WebhookEndpoint endpoint1 = new WebhookEndpoint(tenant, "https://a.example.com", null, 5000, "e1", now);
        WebhookEndpoint endpoint2 = new WebhookEndpoint(tenant, "https://b.example.com", null, 5000, "e2", now);

        Event event = new Event(
                UUID.randomUUID(),
                tenantId,
                "payment.success",
                objectMapper.createObjectNode().put("amount", 100),
                EventStatus.ACCEPTED,
                now
        );

        when(subscriptionMatchingService.findMatchingEndpoints(tenantId, "payment.success"))
                .thenReturn(List.of(endpoint1, endpoint2));
        when(timeService.now()).thenReturn(now);
        when(deliveryRepository.saveAll(org.mockito.ArgumentMatchers.anyList()))
                .thenAnswer(inv -> inv.getArgument(0));

        int count = service.createDeliveries(event);

        assertThat(count).isEqualTo(2);

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<Delivery>> captor = ArgumentCaptor.forClass(List.class);
        verify(deliveryRepository).saveAll(captor.capture());
        assertThat(captor.getValue())
                .hasSize(2)
                .allMatch(d -> d.getStatus() == DeliveryStatus.PENDING);

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<DeliveryDispatchPayload>> dispatchCaptor =
                ArgumentCaptor.forClass(List.class);
        verify(deliveryDispatchPort).dispatch(dispatchCaptor.capture());
        assertThat(dispatchCaptor.getValue())
                .hasSize(2)
                .allSatisfy(payload -> {
                    assertThat(payload.eventId()).isEqualTo(event.getId());
                    assertThat(payload.tenantId()).isEqualTo(tenantId);
                    assertThat(payload.eventType()).isEqualTo("payment.success");
                });
    }

    @Test
    void returnsZeroWhenNoEndpointsMatch() {
        Instant now = Instant.parse("2026-12-08T10:00:00Z");
        UUID tenantId = UUID.randomUUID();
        Event event = new Event(
                UUID.randomUUID(),
                tenantId,
                "unknown.event",
                objectMapper.createObjectNode(),
                EventStatus.ACCEPTED,
                now
        );

        when(subscriptionMatchingService.findMatchingEndpoints(tenantId, "unknown.event"))
                .thenReturn(List.of());

        int count = service.createDeliveries(event);

        assertThat(count).isZero();
        verify(deliveryRepository, never()).saveAll(org.mockito.ArgumentMatchers.any());
        verify(deliveryDispatchPort, never()).dispatch(org.mockito.ArgumentMatchers.any());
    }

    @Test
    void appliesConfiguredMaxAttemptsToCreatedDeliveries() {
        Instant now = Instant.parse("2026-12-13T10:00:00Z");
        UUID tenantId = UUID.randomUUID();
        Tenant tenant = new Tenant("Acme", now);
        WebhookEndpoint endpoint = new WebhookEndpoint(tenant, "https://a.example.com", null, 5000, "e1", now);
        Event event = new Event(
                UUID.randomUUID(),
                tenantId,
                "payment.success",
                objectMapper.createObjectNode().put("amount", 100),
                EventStatus.ACCEPTED,
                now
        );

        var customProps = new com.hookflow.delivery.retry.RetryProperties(
                3,
                java.time.Duration.ofSeconds(5),
                2.0,
                java.time.Duration.ofSeconds(60),
                0.2,
                true,
                java.time.Duration.ofSeconds(60),
                java.time.Duration.ofSeconds(1),
                10
        );
        DeliveryCreationService configuredService = new DeliveryCreationService(
                subscriptionMatchingService,
                deliveryRepository,
                deliveryDispatchPort,
                timeService,
                customProps
        );

        when(subscriptionMatchingService.findMatchingEndpoints(tenantId, "payment.success"))
                .thenReturn(List.of(endpoint));
        when(timeService.now()).thenReturn(now);
        when(deliveryRepository.saveAll(org.mockito.ArgumentMatchers.anyList()))
                .thenAnswer(inv -> inv.getArgument(0));

        configuredService.createDeliveries(event);

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<Delivery>> captor = ArgumentCaptor.forClass(List.class);
        verify(deliveryRepository).saveAll(captor.capture());
        assertThat(captor.getValue())
                .hasSize(1)
                .allMatch(d -> d.getMaxAttempts() == 3);
    }
}
