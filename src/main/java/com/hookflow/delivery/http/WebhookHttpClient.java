package com.hookflow.delivery.http;

import com.hookflow.endpoint.entity.WebhookEndpoint;
import com.hookflow.event.entity.Event;

import tools.jackson.databind.ObjectMapper;

import lombok.RequiredArgsConstructor;

import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.UUID;

@Component
@RequiredArgsConstructor
public class WebhookHttpClient {

    private static final int MAX_RESPONSE_BODY_BYTES = 4000;

    private final HttpClient webhookJavaHttpClient;
    private final ObjectMapper objectMapper;

    public WebhookHttpResult send(
            Event event,
            WebhookEndpoint endpoint
    ) throws IOException, InterruptedException {
        return send(event, endpoint, null, 1);
    }

    public WebhookHttpResult send(
            Event event,
            WebhookEndpoint endpoint,
            UUID deliveryId,
            int attemptNumber
    ) throws IOException, InterruptedException {

        WebhookRequestBody body = new WebhookRequestBody(
                event.getId().toString(),
                event.getEventType(),
                event.getCreatedAt(),
                event.getPayload()
        );

        String jsonBody = objectMapper.writeValueAsString(body);

        HttpRequest.Builder requestBuilder = HttpRequest.newBuilder()
                .uri(URI.create(endpoint.getUrl()))
                .timeout(Duration.ofMillis(endpoint.getTimeoutMs()))
                .header("Content-Type", "application/json")
                .header("Accept", "application/json")
                .header(
                        "X-HookFlow-Event-Id",
                        event.getId().toString()
                )
                .header(
                        "X-HookFlow-Event-Type",
                        event.getEventType()
                )
                .header(
                        "X-HookFlow-Attempt",
                        String.valueOf(attemptNumber)
                );

        if (deliveryId != null) {
            requestBuilder.header("X-HookFlow-Delivery-Id", deliveryId.toString());
        }

        HttpRequest request = requestBuilder
                .POST(HttpRequest.BodyPublishers.ofString(jsonBody))
                .build();

        HttpResponse<InputStream> response = webhookJavaHttpClient.send(
                request,
                HttpResponse.BodyHandlers.ofInputStream()
        );

        String responseBody = readBoundedBody(response.body());
        String retryAfterHeader = response.headers().firstValue("Retry-After").orElse(null);

        return new WebhookHttpResult(response.statusCode(), responseBody, retryAfterHeader);
    }

    private String readBoundedBody(InputStream bodyStream) throws IOException {
        if (bodyStream == null) {
            return null;
        }
        try (InputStream stream = bodyStream) {
            byte[] bytes = stream.readNBytes(MAX_RESPONSE_BODY_BYTES);
            if (bytes.length == 0) {
                return null;
            }
            return new String(bytes, StandardCharsets.UTF_8);
        }
    }

    private record WebhookRequestBody(
            String eventId,
            String eventType,
            java.time.Instant createdAt,
            tools.jackson.databind.JsonNode payload
    ) {}
}
