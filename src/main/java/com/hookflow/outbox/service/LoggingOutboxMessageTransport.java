package com.hookflow.outbox.service;

import com.hookflow.outbox.dto.ClaimedOutboxEvent;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * Module 3.2 placeholder transport before Spring Kafka is introduced in Module 3.4.
 */
@Slf4j
@Component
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
