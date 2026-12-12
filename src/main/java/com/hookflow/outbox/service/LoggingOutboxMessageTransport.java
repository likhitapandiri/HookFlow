package com.hookflow.outbox.service;

import com.hookflow.outbox.dto.ClaimedOutboxEvent;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * Fallback transport used only when {@code hookflow.kafka.enabled=false}.
 */
@Slf4j
@Component
@ConditionalOnProperty(name = "hookflow.kafka.enabled", havingValue = "false")
public class LoggingOutboxMessageTransport implements OutboxMessageTransport {

    @Override
    public void publish(ClaimedOutboxEvent outboxEvent) {
        log.debug(
                "Outbox event {} ready for transport (eventType={}, deliveryId={})",
                outboxEvent.id(),
                outboxEvent.eventType(),
                outboxEvent.deliveryId()
        );
    }
}
