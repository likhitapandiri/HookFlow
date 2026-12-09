package com.hookflow.delivery.dispatch;

import java.util.List;

/**
 * Application boundary between delivery persistence and asynchronous dispatch.
 *
 * <p>Direct network publishing to a message broker across this boundary is unsafe
 * because PostgreSQL and Kafka do not share a transaction (the dual-write problem).
 * In Module 3.1 this port defaults to database polling; Module 3.2 will back it
 * with a PostgreSQL Transactional Outbox inside the same ACID transaction.
 */
public interface DeliveryDispatchPort {

    void dispatch(List<DeliveryDispatchPayload> payloads);
}
