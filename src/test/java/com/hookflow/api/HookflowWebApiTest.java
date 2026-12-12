package com.hookflow.api;

import com.hookflow.common.exception.GlobalExceptionHandler;
import com.hookflow.common.exception.IdempotencyConflictException;
import com.hookflow.common.exception.ResourceNotFoundException;
import com.hookflow.delivery.controller.DeliveryController;
import com.hookflow.delivery.dto.DeliveryAttemptResponse;
import com.hookflow.delivery.entity.DeliveryAttemptStatus;
import com.hookflow.delivery.service.DeliveryHistoryService;
import com.hookflow.endpoint.controller.WebhookEndpointController;
import com.hookflow.endpoint.dto.CreateEndpointResponse;
import com.hookflow.endpoint.dto.EndpointResponse;
import com.hookflow.endpoint.entity.EndpointStatus;
import com.hookflow.endpoint.service.WebhookEndpointService;
import com.hookflow.event.controller.EventController;
import com.hookflow.event.dto.EventDeliveryResponse;
import com.hookflow.event.dto.PublishEventResponse;
import com.hookflow.event.service.EventDeliveryQueryService;
import com.hookflow.event.service.EventPublishingService;
import com.hookflow.security.ApiKeyAuthenticationFilter;
import com.hookflow.security.ApiKeyGenerator;
import com.hookflow.security.SecurityConfiguration;
import com.hookflow.security.TenantPrincipal;
import com.hookflow.security.entity.ApiKey;
import com.hookflow.security.repository.ApiKeyRepository;
import com.hookflow.tenant.controller.TenantController;
import com.hookflow.tenant.dto.TenantRegistrationResponse;
import com.hookflow.tenant.entity.Tenant;
import com.hookflow.tenant.service.TenantRegistrationService;
import com.hookflow.tenant.service.TenantService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = {
        TenantController.class,
        WebhookEndpointController.class,
        EventController.class,
        DeliveryController.class
})
@Import({
        SecurityConfiguration.class,
        ApiKeyAuthenticationFilter.class,
        ApiKeyGenerator.class,
        GlobalExceptionHandler.class
})
class HookflowWebApiTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ApiKeyGenerator apiKeyGenerator;

    @MockitoBean
    private ApiKeyRepository apiKeyRepository;
    @MockitoBean
    private TenantRegistrationService tenantRegistrationService;
    @MockitoBean
    private TenantService tenantService;
    @MockitoBean
    private WebhookEndpointService webhookEndpointService;
    @MockitoBean
    private EventPublishingService eventPublishingService;
    @MockitoBean
    private EventDeliveryQueryService eventDeliveryQueryService;
    @MockitoBean
    private DeliveryHistoryService deliveryHistoryService;

    private UUID tenantId;
    private String rawApiKey;
    private final Instant now = Instant.parse("2026-12-08T10:00:00Z");

    @BeforeEach
    void setUpApiKey() {
        tenantId = UUID.randomUUID();
        Tenant tenant = new Tenant("Acme Corp", now);
        ReflectionTestUtils.setField(tenant, "id", tenantId);

        ApiKeyGenerator.GeneratedApiKey generated = apiKeyGenerator.generate();
        rawApiKey = generated.rawKey();

        ApiKey apiKey = new ApiKey(tenant, generated.keyId(), generated.hash(), "Default", now);
        when(apiKeyRepository.findByKeyId(generated.keyId())).thenReturn(Optional.of(apiKey));
    }

    @Test
    void registerTenantIsPublicAndReturns201() throws Exception {
        UUID createdId = UUID.randomUUID();
        when(tenantRegistrationService.register("Acme Corp"))
                .thenReturn(new TenantRegistrationResponse(createdId, "Acme Corp", "hf_live_x.y"));

        mockMvc.perform(post("/api/v1/tenants/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Acme Corp\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.tenantId").value(createdId.toString()))
                .andExpect(jsonPath("$.tenantName").value("Acme Corp"))
                .andExpect(jsonPath("$.apiKey").value("hf_live_x.y"));
    }

    @Test
    void protectedEndpointsRejectMissingOrInvalidApiKey() throws Exception {
        mockMvc.perform(get("/api/v1/tenants/me"))
                .andExpect(status().is4xxClientError());

        mockMvc.perform(get("/api/v1/tenants/me")
                        .header("X-API-Key", "invalid_key"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void getMyTenantReturnsAuthenticatedTenant() throws Exception {
        Tenant tenant = new Tenant("Acme Corp", now);
        ReflectionTestUtils.setField(tenant, "id", tenantId);
        when(tenantService.getTenant(tenantId)).thenReturn(tenant);

        mockMvc.perform(get("/api/v1/tenants/me")
                        .header("X-API-Key", rawApiKey))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("Acme Corp"))
                .andExpect(jsonPath("$.status").value("ACTIVE"));
    }

    @Test
    void createEndpointValidatesHttpsUrlAndReturns404ForMissingEndpoint() throws Exception {
        mockMvc.perform(post("/api/v1/endpoints")
                        .header("X-API-Key", rawApiKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "url": "http://insecure.example.com/hook",
                                  "eventTypes": ["payment.success"]
                                }
                                """))
                .andExpect(status().isBadRequest());

        UUID endpointId = UUID.randomUUID();
        when(webhookEndpointService.create(eq(tenantId), any()))
                .thenReturn(new CreateEndpointResponse(
                        new EndpointResponse(
                                endpointId,
                                "https://hooks.example.com/pay",
                                "Payments",
                                EndpointStatus.ACTIVE,
                                5000,
                                List.of("payment.success"),
                                now,
                                now
                        ),
                        "whsec_secret_123"
                ));

        mockMvc.perform(post("/api/v1/endpoints")
                        .header("X-API-Key", rawApiKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "url": "https://hooks.example.com/pay",
                                  "description": "Payments",
                                  "eventTypes": ["payment.success"]
                                }
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.endpoint.id").value(endpointId.toString()))
                .andExpect(jsonPath("$.signingSecret").value("whsec_secret_123"));

        UUID missingEndpointId = UUID.randomUUID();
        doThrow(new ResourceNotFoundException("Endpoint not found"))
                .when(webhookEndpointService).deactivate(tenantId, missingEndpointId);

        mockMvc.perform(post("/api/v1/endpoints/{id}/deactivate", missingEndpointId)
                        .header("X-API-Key", rawApiKey))
                .andExpect(status().isNotFound());
    }

    @Test
    void publishEventValidatesPayloadAndReturns202() throws Exception {
        UUID eventId = UUID.randomUUID();
        when(eventPublishingService.publishEvent(eq(new TenantPrincipal(tenantId, "Acme Corp")), any(), eq(null)))
                .thenReturn(new PublishEventResponse(eventId, "payment.success", "ACCEPTED", now, false));

        mockMvc.perform(post("/api/v1/events")
                        .header("X-API-Key", rawApiKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "eventType": "payment.success",
                                  "payload": {"paymentId": "PAY-1001", "amount": 1500}
                                }
                                """))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.eventId").value(eventId.toString()))
                .andExpect(jsonPath("$.status").value("ACCEPTED"))
                .andExpect(jsonPath("$.duplicate").value(false));

        mockMvc.perform(post("/api/v1/events")
                        .header("X-API-Key", rawApiKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "eventType": "payment.success",
                                  "payload": ["not-an-object"]
                                }
                                """))
                .andExpect(status().isBadRequest());

        mockMvc.perform(post("/api/v1/events")
                        .header("X-API-Key", rawApiKey)
                        .contentType(MediaType.TEXT_PLAIN)
                        .content("plain text"))
                .andExpect(status().isUnsupportedMediaType());
    }

    @Test
    void publishEventHandlesIdempotentReplayAndConflict() throws Exception {
        UUID eventId = UUID.randomUUID();
        when(eventPublishingService.publishEvent(
                eq(new TenantPrincipal(tenantId, "Acme Corp")), any(), eq("pay-101")
        )).thenReturn(new PublishEventResponse(eventId, "payment.success", "ACCEPTED", now, true));

        mockMvc.perform(post("/api/v1/events")
                        .header("X-API-Key", rawApiKey)
                        .header("Idempotency-Key", "pay-101")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "eventType": "payment.success",
                                  "payload": {"paymentId": "PAY-101"}
                                }
                                """))
                .andExpect(status().isAccepted())
                .andExpect(header().string("X-Idempotent-Replay", "true"))
                .andExpect(jsonPath("$.eventId").value(eventId.toString()))
                .andExpect(jsonPath("$.duplicate").value(true));

        when(eventPublishingService.publishEvent(
                eq(new TenantPrincipal(tenantId, "Acme Corp")), any(), eq("pay-conflict")
        )).thenThrow(new IdempotencyConflictException("Payload mismatch"));

        mockMvc.perform(post("/api/v1/events")
                        .header("X-API-Key", rawApiKey)
                        .header("Idempotency-Key", "pay-conflict")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "eventType": "payment.success",
                                  "payload": {"paymentId": "PAY-999"}
                                }
                                """))
                .andExpect(status().isConflict());
    }

    @Test
    void queryEventDeliveriesAndAttemptHistory() throws Exception {
        UUID eventId = UUID.randomUUID();
        UUID deliveryId = UUID.randomUUID();
        UUID endpointId = UUID.randomUUID();

        when(eventDeliveryQueryService.getDeliveriesForEvent(new TenantPrincipal(tenantId, "Acme Corp"), eventId))
                .thenReturn(List.of(new EventDeliveryResponse(
                        deliveryId,
                        endpointId,
                        "DELIVERED",
                        1,
                        now,
                        now.plusSeconds(1)
                )));

        when(deliveryHistoryService.getHistory(deliveryId, tenantId))
                .thenReturn(List.of(new DeliveryAttemptResponse(
                        UUID.randomUUID(),
                        1,
                        DeliveryAttemptStatus.SUCCEEDED,
                        now,
                        now.plusSeconds(1),
                        200,
                        "{\"ok\":true}",
                        null
                )));

        mockMvc.perform(get("/api/v1/events/{eventId}/deliveries", eventId)
                        .header("X-API-Key", rawApiKey))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].deliveryId").value(deliveryId.toString()))
                .andExpect(jsonPath("$[0].status").value("DELIVERED"));

        mockMvc.perform(get("/api/v1/deliveries/{deliveryId}/attempts", deliveryId)
                        .header("X-API-Key", rawApiKey))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].attemptNumber").value(1))
                .andExpect(jsonPath("$[0].status").value("SUCCEEDED"))
                .andExpect(jsonPath("$[0].responseStatus").value(200));
    }

    @Test
    void returns409ConflictOnOptimisticLockingFailure() throws Exception {
        UUID endpointId = UUID.randomUUID();
        when(webhookEndpointService.update(eq(tenantId), eq(endpointId), any()))
                .thenThrow(new OptimisticLockingFailureException("stale version"));

        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .put("/api/v1/endpoints/{id}", endpointId)
                        .header("X-API-Key", rawApiKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "url": "https://hooks.example.com/updated",
                                  "description": "Updated",
                                  "timeoutMs": 5000
                                }
                                """))
                .andExpect(status().isConflict());
    }
}
