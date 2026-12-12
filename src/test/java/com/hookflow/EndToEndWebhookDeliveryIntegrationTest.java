package com.hookflow;

import com.hookflow.common.time.TimeService;
import com.hookflow.delivery.entity.DeliveryStatus;
import com.hookflow.delivery.worker.DeliveryWorker;
import com.hookflow.endpoint.entity.EndpointSubscription;
import com.hookflow.endpoint.entity.WebhookEndpoint;
import com.hookflow.endpoint.repository.EndpointSubscriptionRepository;
import com.hookflow.endpoint.repository.WebhookEndpointRepository;
import com.hookflow.outbox.entity.OutboxStatus;
import com.hookflow.outbox.repository.OutboxEventRepository;
import com.hookflow.outbox.worker.OutboxPublisher;
import com.hookflow.security.SecretEncryptionService;
import com.hookflow.support.MockWebhookReceiver;
import com.hookflow.tenant.entity.Tenant;
import com.hookflow.tenant.repository.TenantRepository;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.ActiveProfiles;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@Tag("integration")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
class EndToEndWebhookDeliveryIntegrationTest {

    @LocalServerPort
    private int port;

    @Autowired
    private ObjectMapper objectMapper;
    @Autowired
    private TenantRepository tenantRepository;
    @Autowired
    private WebhookEndpointRepository endpointRepository;
    @Autowired
    private EndpointSubscriptionRepository subscriptionRepository;
    @Autowired
    private SecretEncryptionService encryptionService;
    @Autowired
    private TimeService timeService;
    @Autowired
    private DeliveryWorker deliveryWorker;
    @Autowired
    private OutboxEventRepository outboxEventRepository;
    @Autowired
    private OutboxPublisher outboxPublisher;

    private final HttpClient httpClient = HttpClient.newHttpClient();

    private String url(String path) {
        return "http://localhost:" + port + path;
    }

    @Test
    void publishesEventDeliversToMockReceiverAndEnforcesTenantIsolation() throws Exception {
        // 1. Register Tenant A and Tenant B via HTTP API
        JsonNode tenantA = registerTenant("Tenant A");
        JsonNode tenantB = registerTenant("Tenant B");

        String apiKeyA = tenantA.get("apiKey").asString();
        String apiKeyB = tenantB.get("apiKey").asString();
        UUID tenantAId = UUID.fromString(tenantA.get("tenantId").asString());

        try (MockWebhookReceiver receiver = new MockWebhookReceiver()) {
            receiver.enqueueStatus(200, "{\"ok\":true}");

            // 2. Register an HTTP mock endpoint for Tenant A
            Tenant tenantEntity = tenantRepository.findById(tenantAId).orElseThrow();
            var now = timeService.now();
            WebhookEndpoint endpoint = endpointRepository.save(new WebhookEndpoint(
                    tenantEntity,
                    receiver.webhookUrl("/hook"),
                    "Mock receiver",
                    3000,
                    encryptionService.encrypt("whsec_e2e_secret"),
                    now
            ));
            subscriptionRepository.save(new EndpointSubscription(endpoint, "payment.success", now));

            // 3. Publish an event as Tenant A with Idempotency-Key and verify duplicate safety
            String idempotencyKey = "e2e-pay-" + UUID.randomUUID();
            String eventBody = """
                    {
                      "eventType": "payment.success",
                      "payload": {"paymentId": "PAY-E2E-1", "amount": 2500}
                    }
                    """;

            HttpRequest publishRequest = HttpRequest.newBuilder()
                    .uri(URI.create(url("/api/v1/events")))
                    .header("Content-Type", "application/json")
                    .header("X-API-Key", apiKeyA)
                    .header("Idempotency-Key", idempotencyKey)
                    .POST(HttpRequest.BodyPublishers.ofString(eventBody))
                    .build();

            HttpResponse<String> publishResponse =
                    httpClient.send(publishRequest, HttpResponse.BodyHandlers.ofString());
            assertThat(publishResponse.statusCode()).isEqualTo(202);

            String eventId = objectMapper.readTree(publishResponse.body()).get("eventId").asString();

            // Repeated request with same Idempotency-Key returns same eventId and X-Idempotent-Replay: true
            HttpResponse<String> duplicateResponse =
                    httpClient.send(publishRequest, HttpResponse.BodyHandlers.ofString());
            assertThat(duplicateResponse.statusCode()).isEqualTo(202);
            assertThat(duplicateResponse.headers().firstValue("X-Idempotent-Replay")).contains("true");
            assertThat(objectMapper.readTree(duplicateResponse.body()).get("eventId").asString()).isEqualTo(eventId);

            // Different tenant reusing the same Idempotency-Key creates its own independent event
            HttpRequest tenantBRequest = HttpRequest.newBuilder()
                    .uri(URI.create(url("/api/v1/events")))
                    .header("Content-Type", "application/json")
                    .header("X-API-Key", apiKeyB)
                    .header("Idempotency-Key", idempotencyKey)
                    .POST(HttpRequest.BodyPublishers.ofString(eventBody))
                    .build();
            HttpResponse<String> tenantBResponse =
                    httpClient.send(tenantBRequest, HttpResponse.BodyHandlers.ofString());
            assertThat(tenantBResponse.statusCode()).isEqualTo(202);
            assertThat(objectMapper.readTree(tenantBResponse.body()).get("eventId").asString()).isNotEqualTo(eventId);

            HttpResponse<String> initialDeliveriesResponse = httpClient.send(
                    HttpRequest.newBuilder()
                            .uri(URI.create(url("/api/v1/events/" + eventId + "/deliveries")))
                            .header("X-API-Key", apiKeyA)
                            .GET()
                            .build(),
                    HttpResponse.BodyHandlers.ofString()
            );
            assertThat(initialDeliveriesResponse.statusCode()).isEqualTo(200);
            JsonNode initialDeliveries = objectMapper.readTree(initialDeliveriesResponse.body());
            assertThat(initialDeliveries).hasSize(1);
            String deliveryId = initialDeliveries.get(0).get("deliveryId").asString();
            UUID deliveryUuid = UUID.fromString(deliveryId);
            assertThat(outboxEventRepository.findByDeliveryIdOrderByCreatedAtAsc(deliveryUuid))
                    .hasSize(1)
                    .allMatch(o -> o.getStatus() == OutboxStatus.PENDING);

            // 4. Publish outbox to Kafka; DeliveryKafkaConsumer claims and delivers to MockWebhookReceiver
            outboxPublisher.publishPendingEvents();
            assertThat(outboxEventRepository.findByDeliveryIdOrderByCreatedAtAsc(deliveryUuid))
                    .hasSize(1)
                    .allMatch(o -> o.getStatus() == OutboxStatus.PUBLISHED);
            assertThat(receiver.awaitRequests(1, Duration.ofSeconds(10))).isTrue();

            // 5. Verify delivery status and attempt history via API as Tenant A
            HttpResponse<String> deliveriesResponse = httpClient.send(
                    HttpRequest.newBuilder()
                            .uri(URI.create(url("/api/v1/events/" + eventId + "/deliveries")))
                            .header("X-API-Key", apiKeyA)
                            .GET()
                            .build(),
                    HttpResponse.BodyHandlers.ofString()
            );
            assertThat(deliveriesResponse.statusCode()).isEqualTo(200);
            JsonNode deliveries = objectMapper.readTree(deliveriesResponse.body());
            assertThat(deliveries).hasSize(1);
            assertThat(deliveries.get(0).get("status").asString()).isEqualTo(DeliveryStatus.DELIVERED.name());

            HttpResponse<String> attemptsResponse = httpClient.send(
                    HttpRequest.newBuilder()
                            .uri(URI.create(url("/api/v1/deliveries/" + deliveryId + "/attempts")))
                            .header("X-API-Key", apiKeyA)
                            .GET()
                            .build(),
                    HttpResponse.BodyHandlers.ofString()
            );
            assertThat(attemptsResponse.statusCode()).isEqualTo(200);
            JsonNode attempts = objectMapper.readTree(attemptsResponse.body());
            assertThat(attempts).hasSize(1);
            assertThat(attempts.get(0).get("responseStatus").asInt()).isEqualTo(200);
            assertThat(attempts.get(0).get("responseBody").asString()).isEqualTo("{\"ok\":true}");

            // 6. Verify Tenant B cannot access Tenant A's event or delivery
            HttpResponse<String> tenantBEventQuery = httpClient.send(
                    HttpRequest.newBuilder()
                            .uri(URI.create(url("/api/v1/events/" + eventId + "/deliveries")))
                            .header("X-API-Key", apiKeyB)
                            .GET()
                            .build(),
                    HttpResponse.BodyHandlers.ofString()
            );
            assertThat(tenantBEventQuery.statusCode()).isEqualTo(404);
        }
    }

    private JsonNode registerTenant(String name) throws Exception {
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(url("/api/v1/tenants/register")))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString("{\"name\":\"" + name + "\"}"))
                .build();
        HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).isEqualTo(201);
        return objectMapper.readTree(response.body());
    }
}
