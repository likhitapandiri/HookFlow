package com.hookflow.delivery.http;

import com.hookflow.endpoint.entity.WebhookEndpoint;
import com.hookflow.event.entity.Event;
import com.hookflow.event.entity.EventStatus;
import com.hookflow.support.MockWebhookReceiver;
import com.hookflow.tenant.entity.Tenant;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.net.http.HttpClient;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class WebhookHttpClientTest {

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final HttpClient javaHttpClient = new WebhookHttpConfiguration()
            .webhookJavaHttpClient(Duration.ofSeconds(2));
    private final WebhookHttpClient webhookHttpClient =
            new WebhookHttpClient(javaHttpClient, objectMapper);

    private Event sampleEvent() {
        return new Event(
                UUID.randomUUID(),
                UUID.randomUUID(),
                "payment.success",
                objectMapper.createObjectNode().put("paymentId", "PAY-1001").put("amount", 1500),
                EventStatus.ACCEPTED,
                Instant.parse("2026-12-08T10:00:00Z")
        );
    }

    private WebhookEndpoint endpointFor(String url, int timeoutMs) {
        return new WebhookEndpoint(
                new Tenant("Acme", Instant.now()),
                url,
                "Test receiver",
                timeoutMs,
                "enc",
                Instant.now()
        );
    }

    @Test
    void deliversWebhookAndRecordsHttp200PayloadAndHeaders() throws Exception {
        try (MockWebhookReceiver receiver = new MockWebhookReceiver()) {
            receiver.enqueueStatus(200, "{\"received\":true}");
            Event event = sampleEvent();
            UUID deliveryId = UUID.randomUUID();
            WebhookEndpoint endpoint = endpointFor(receiver.webhookUrl("/payments"), 2000);

            WebhookHttpResult result = webhookHttpClient.send(event, endpoint, deliveryId, 2);

            assertThat(result.isSuccessful()).isTrue();
            assertThat(result.statusCode()).isEqualTo(200);
            assertThat(result.responseBody()).isEqualTo("{\"received\":true}");

            assertThat(receiver.recordedRequests()).hasSize(1);
            MockWebhookReceiver.RecordedRequest recorded = receiver.recordedRequests().get(0);
            assertThat(recorded.method()).isEqualTo("POST");
            assertThat(recorded.path()).isEqualTo("/payments");
            assertThat(recorded.firstHeader("X-HookFlow-Event-Id")).isEqualTo(event.getId().toString());
            assertThat(recorded.firstHeader("X-HookFlow-Event-Type")).isEqualTo("payment.success");
            assertThat(recorded.firstHeader("X-HookFlow-Delivery-Id")).isEqualTo(deliveryId.toString());
            assertThat(recorded.firstHeader("X-HookFlow-Attempt")).isEqualTo("2");

            JsonNode parsedBody = objectMapper.readTree(recorded.body());
            assertThat(parsedBody.get("eventId").asString()).isEqualTo(event.getId().toString());
            assertThat(parsedBody.get("eventType").asString()).isEqualTo("payment.success");
            assertThat(parsedBody.get("payload").get("paymentId").asString()).isEqualTo("PAY-1001");
        }
    }

    @Test
    void simulatesHttp429_500_503Failures() throws Exception {
        try (MockWebhookReceiver receiver = new MockWebhookReceiver()) {
            receiver.enqueueStatus(500, "internal error");
            receiver.enqueueStatus(503, "service unavailable");
            receiver.enqueueStatus(429, "rate limited");

            Event event = sampleEvent();
            WebhookEndpoint endpoint = endpointFor(receiver.webhookUrl(), 2000);

            WebhookHttpResult r500 = webhookHttpClient.send(event, endpoint);
            WebhookHttpResult r503 = webhookHttpClient.send(event, endpoint);
            WebhookHttpResult r429 = webhookHttpClient.send(event, endpoint);

            assertThat(r500.isSuccessful()).isFalse();
            assertThat(r500.statusCode()).isEqualTo(500);
            assertThat(r503.statusCode()).isEqualTo(503);
            assertThat(r429.statusCode()).isEqualTo(429);
        }
    }

    @Test
    void timesOutOnSlowWebhookResponse() throws Exception {
        try (MockWebhookReceiver receiver = new MockWebhookReceiver()) {
            receiver.enqueueSlowResponse(200, Duration.ofMillis(800), "too late");
            Event event = sampleEvent();
            WebhookEndpoint endpoint = endpointFor(receiver.webhookUrl(), 150);

            assertThatThrownBy(() -> webhookHttpClient.send(event, endpoint))
                    .isInstanceOf(HttpTimeoutException.class);
        }
    }

    @Test
    void throwsIoExceptionOnConnectionDropAndConnectionRefused() throws Exception {
        String closedUrl;
        try (MockWebhookReceiver receiver = new MockWebhookReceiver()) {
            receiver.enqueueConnectionFailure();
            Event event = sampleEvent();
            WebhookEndpoint endpoint = endpointFor(receiver.webhookUrl(), 1000);

            assertThatThrownBy(() -> webhookHttpClient.send(event, endpoint))
                    .isInstanceOf(IOException.class);

            closedUrl = receiver.webhookUrl();
        }

        Event event = sampleEvent();
        WebhookEndpoint unreachableEndpoint = endpointFor(closedUrl, 1000);

        assertThatThrownBy(() -> webhookHttpClient.send(event, unreachableEndpoint))
                .isInstanceOf(IOException.class);
    }

    @Test
    void capturesRetryAfterHeaderWhenPresent() throws Exception {
        try (MockWebhookReceiver receiver = new MockWebhookReceiver()) {
            receiver.enqueueResponse(
                    429,
                    "rate limited",
                    java.util.Map.of("Retry-After", "45"),
                    Duration.ZERO
            );

            WebhookHttpResult result = webhookHttpClient.send(
                    sampleEvent(),
                    endpointFor(receiver.webhookUrl(), 2000)
            );

            assertThat(result.statusCode()).isEqualTo(429);
            assertThat(result.retryAfterHeader()).isEqualTo("45");
        }
    }

    @Test
    void truncatesResponseBodyToMax4000Bytes() throws Exception {
        try (MockWebhookReceiver receiver = new MockWebhookReceiver()) {
            receiver.enqueueStatus(502, "A".repeat(6000));
            WebhookHttpResult result = webhookHttpClient.send(
                    sampleEvent(),
                    endpointFor(receiver.webhookUrl(), 2000)
            );

            assertThat(result.statusCode()).isEqualTo(502);
            assertThat(result.responseBody()).hasSize(4000);
        }
    }
}
