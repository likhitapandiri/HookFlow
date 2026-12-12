package com.hookflow.messaging.producer;

import com.hookflow.messaging.config.HookflowKafkaProperties;
import com.hookflow.messaging.dto.DeliveryReadyMessage;
import com.hookflow.outbox.dto.ClaimedOutboxEvent;
import com.hookflow.outbox.service.OutboxMessageTransport;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.SendResult;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * Publishes claimed outbox events to Kafka and blocks for broker confirmation
 * outside any database transaction before the outbox record is marked PUBLISHED.
 */
@Slf4j
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "hookflow.kafka.enabled", havingValue = "true", matchIfMissing = true)
public class KafkaOutboxMessageTransport implements OutboxMessageTransport {

    private final KafkaTemplate<String, DeliveryReadyMessage> deliveryKafkaTemplate;
    private final HookflowKafkaProperties kafkaProperties;

    @Override
    public void publish(ClaimedOutboxEvent outboxEvent) {
        DeliveryReadyMessage message = toMessage(outboxEvent);
        String topic = kafkaProperties.topics().deliveryReady();
        String key = resolveMessageKey(message);

        try {
            SendResult<String, DeliveryReadyMessage> result = deliveryKafkaTemplate
                    .send(topic, key, message)
                    .get(kafkaProperties.sendTimeoutSeconds(), TimeUnit.SECONDS);

            log.debug(
                    "Published delivery {} to topic={}, partition={}, offset={}",
                    message.deliveryId(),
                    result.getRecordMetadata().topic(),
                    result.getRecordMetadata().partition(),
                    result.getRecordMetadata().offset()
            );
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while publishing outbox event to Kafka", exception);
        } catch (ExecutionException | TimeoutException exception) {
            Throwable cause = exception instanceof ExecutionException && exception.getCause() != null
                    ? exception.getCause()
                    : exception;
            throw new IllegalStateException(
                    "Failed to publish delivery " + message.deliveryId() + " to Kafka: " + cause.getMessage(),
                    cause
            );
        }
    }

    private DeliveryReadyMessage toMessage(ClaimedOutboxEvent outboxEvent) {
        JsonNode payload = outboxEvent.payload();
        UUID messageId = readUuid(payload, "messageId", outboxEvent.id());
        UUID deliveryId = readUuid(payload, "deliveryId", outboxEvent.deliveryId());
        UUID eventId = readUuid(payload, "eventId", null);
        UUID tenantId = readUuid(payload, "tenantId", null);
        String eventType = payload != null && payload.hasNonNull("eventType")
                ? payload.get("eventType").asString()
                : outboxEvent.eventType();

        return new DeliveryReadyMessage(messageId, deliveryId, eventId, tenantId, eventType);
    }

    private UUID readUuid(JsonNode payload, String field, UUID fallback) {
        if (payload != null && payload.hasNonNull(field)) {
            return UUID.fromString(payload.get(field).asString());
        }
        return fallback;
    }

    private String resolveMessageKey(DeliveryReadyMessage message) {
        return switch (kafkaProperties.messageKeyStrategy()) {
            case TENANT_ID -> message.tenantId() != null
                    ? message.tenantId().toString()
                    : message.deliveryId().toString();
            case DELIVERY_ID, ENDPOINT_ID -> message.deliveryId().toString();
        };
    }
}
