package com.hookflow.outbox.service;

import com.hookflow.common.time.TimeService;
import com.hookflow.delivery.dispatch.DeliveryDispatchPayload;
import com.hookflow.delivery.dispatch.DeliveryDispatchPort;
import com.hookflow.outbox.entity.OutboxEvent;
import com.hookflow.outbox.repository.OutboxEventRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Transactional Outbox implementation of {@link DeliveryDispatchPort}.
 *
 * <p>Persists one {@link OutboxEvent} row per newly created delivery inside the
 * caller's active PostgreSQL transaction ({@link Propagation#MANDATORY}),
 * eliminating the dual-write gap before Kafka publication.
 */
@Component
@RequiredArgsConstructor
public class OutboxDeliveryDispatchAdapter implements DeliveryDispatchPort {

    public static final String EVENT_TYPE_DELIVERY_READY = "delivery.ready";

    private final OutboxEventRepository outboxEventRepository;
    private final ObjectMapper objectMapper;
    private final TimeService timeService;

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void dispatch(List<DeliveryDispatchPayload> payloads) {
        if (payloads == null || payloads.isEmpty()) {
            return;
        }

        Instant now = timeService.now();
        List<OutboxEvent> outboxEvents = payloads.stream()
                .map(payload -> toOutboxEvent(payload, now))
                .toList();

        outboxEventRepository.saveAll(outboxEvents);
    }

    private OutboxEvent toOutboxEvent(DeliveryDispatchPayload dispatchPayload, Instant now) {
        UUID outboxId = UUID.randomUUID();
        ObjectNode jsonPayload = objectMapper.createObjectNode();
        jsonPayload.put("messageId", outboxId.toString());
        jsonPayload.put("deliveryId", dispatchPayload.deliveryId().toString());
        jsonPayload.put("eventId", dispatchPayload.eventId().toString());
        jsonPayload.put("tenantId", dispatchPayload.tenantId().toString());
        jsonPayload.put("eventType", dispatchPayload.eventType());

        return new OutboxEvent(
                outboxId,
                dispatchPayload.deliveryId(),
                EVENT_TYPE_DELIVERY_READY,
                jsonPayload,
                now
        );
    }
}
