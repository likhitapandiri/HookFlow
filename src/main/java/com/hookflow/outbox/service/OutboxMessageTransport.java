package com.hookflow.outbox.service;

import com.hookflow.outbox.dto.ClaimedOutboxEvent;

/**
 * Transport boundary used by {@code OutboxPublisher} to emit claimed outbox events.
 *
 * <p>Module 3.2 uses a local logging transport; Module 3.4 swaps in a Kafka producer
 * implementation without modifying outbox claiming or transaction boundaries.
 */
public interface OutboxMessageTransport {

    void publish(ClaimedOutboxEvent outboxEvent);
}
