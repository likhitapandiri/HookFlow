package com.hookflow.event.service;

import com.hookflow.common.time.TimeService;
import com.hookflow.delivery.service.DeliveryCreationService;
import com.hookflow.event.dto.PublishEventRequest;
import com.hookflow.event.dto.PublishEventResponse;
import com.hookflow.event.entity.Event;
import com.hookflow.event.repository.EventRepository;
import com.hookflow.security.TenantPrincipal;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class EventPublishingServiceImplTest {

    @Mock
    private EventRepository eventRepository;
    @Mock
    private TimeService timeService;
    @Mock
    private DeliveryCreationService deliveryCreationService;

    private EventPublishingServiceImpl service;
    private final ObjectMapper objectMapper = new ObjectMapper();

    @BeforeEach
    void setUp() {
        service = new EventPublishingServiceImpl(
                eventRepository,
                timeService,
                deliveryCreationService
        );
    }

    @Test
    void publishEventPersistsLowercaseEventTypeAndCreatesDeliveries() {
        Instant now = Instant.parse("2026-12-08T10:00:00Z");
        UUID tenantId = UUID.randomUUID();
        TenantPrincipal principal = new TenantPrincipal(tenantId, "Acme");
        var payload = objectMapper.createObjectNode().put("paymentId", "PAY-1001");
        PublishEventRequest request = new PublishEventRequest("Payment.Success", payload);

        when(timeService.now()).thenReturn(now);
        when(eventRepository.save(any(Event.class))).thenAnswer(inv -> inv.getArgument(0));

        PublishEventResponse response = service.publishEvent(principal, request);

        assertThat(response.eventId()).isNotNull();
        assertThat(response.eventType()).isEqualTo("payment.success");
        assertThat(response.status()).isEqualTo("ACCEPTED");
        assertThat(response.createdAt()).isEqualTo(now);
        verify(deliveryCreationService).createDeliveries(any(Event.class));
    }

    @Test
    void publishEventRejectsNonObjectJsonPayload() {
        TenantPrincipal principal = new TenantPrincipal(UUID.randomUUID(), "Acme");
        var arrayPayload = objectMapper.createArrayNode().add("item1");
        PublishEventRequest request = new PublishEventRequest("payment.success", arrayPayload);

        assertThatThrownBy(() -> service.publishEvent(principal, request))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Payload must be a JSON object");
    }
}
