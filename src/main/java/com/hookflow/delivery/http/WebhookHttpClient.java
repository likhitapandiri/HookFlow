
package com.hookflow.delivery.http;

import com.hookflow.endpoint.entity.WebhookEndpoint;
import com.hookflow.event.entity.Event;

import tools.jackson.databind.ObjectMapper;
import tools.jackson.core.JacksonException;

import lombok.RequiredArgsConstructor;

import org.springframework.stereotype.Component;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

@Component
@RequiredArgsConstructor
public class WebhookHttpClient {

    private final HttpClient webhookJavaHttpClient;
    private final ObjectMapper objectMapper;

    public WebhookHttpResult send(
            Event event,
            WebhookEndpoint endpoint
    ) throws IOException, InterruptedException {

        WebhookRequestBody body = new WebhookRequestBody(
                event.getId().toString(),
                event.getEventType(),
                event.getCreatedAt(),
                event.getPayload()
        );

        String jsonBody = objectMapper.writeValueAsString(body);

        HttpRequest request = HttpRequest.newBuilder()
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
                .POST(HttpRequest.BodyPublishers.ofString(jsonBody))
                .build();

        HttpResponse<Void> response = webhookJavaHttpClient.send(
                request,
                HttpResponse.BodyHandlers.discarding()
        );

        return new WebhookHttpResult(response.statusCode());
    }

    private record WebhookRequestBody(
            String eventId,
            String eventType,
            java.time.Instant createdAt,
            tools.jackson.databind.JsonNode payload
    ) {}
}
