# HookFlow — Module 3.4: Spring Kafka Integration

## 1. Overview

Module 3.4 connects the **Transactional Outbox** (Module 3.2) and **Kafka Topology** (Module 3.3) to Spring Kafka:

```text
OutboxPublisher
   |
   v
KafkaOutboxMessageTransport (KafkaTemplate)
   |  [JSON serialized DeliveryReadyMessage, keyed by deliveryId]
   v
Topic: hookflow.delivery.ready (3 partitions)
   |
   v
DeliveryKafkaConsumer (@KafkaListener, group: hookflow-delivery-workers)
   |
   v
DeliveryClaimService.claimPendingDeliveryById(deliveryId)  <-- PostgreSQL source of truth
   |
   v
DeliveryWorker.processDelivery(claimedDelivery)
   |
   v
Manual Offset Ack (Acknowledgment.acknowledge())
```

---

## 2. Message Serialization Contract

Kafka messages carry [`DeliveryReadyMessage`](../../src/main/java/com/hookflow/messaging/dto/DeliveryReadyMessage.java):

```json
{
  "messageId": "a17d5e60-9c4b-4b5c-8a12-7f4a1c9d1234",
  "deliveryId": "b92c1110-1a2b-4c3d-9e10-112233445566",
  "eventId": "c83d2220-2b3c-4d4e-af20-223344556677",
  "tenantId": "d74e3330-3c4d-4e5f-b030-334455667788",
  "eventType": "payment.success"
}
```

- **Key**: `StringSerializer` (default `deliveryId` string via `hookflow.kafka.message-key-strategy=DELIVERY_ID`).
- **Value**: `JacksonJsonSerializer` with `noTypeInfo()` (clean JSON without `__TypeId__` Java class coupling).
- **Consumer deserialization**: `ErrorHandlingDeserializer` wrapping `JacksonJsonDeserializer<>(DeliveryReadyMessage.class, false)` with `ignoreTypeHeaders()` and trusted package `com.hookflow.messaging.dto`.
- **Why only `deliveryId` (and correlation IDs), not the full event payload?**:
  - Event payloads can be up to 1 MB and change status independently across retries.
  - Loading from PostgreSQL guarantees the worker sees the **latest authoritative delivery state** (`PENDING`, `PROCESSING`, `DELIVERED`, `FAILED`), endpoint URL, timeout, and payload.

---

## 3. Producer (`KafkaOutboxMessageTransport`)

Configured in [`KafkaConfiguration`](../../src/main/java/com/hookflow/messaging/config/KafkaConfiguration.java):

- `acks = "all"` and `enable.idempotence = true` for broker durability and retry safety.
- `retries = 3`, `request.timeout.ms = 5000`, `delivery.timeout.ms = 15000`.
- `KafkaOutboxMessageTransport.publish(...)` calls `.get(sendTimeoutSeconds, TimeUnit.SECONDS)` **outside any PostgreSQL transaction** so `OutboxResultService.markPublished(...)` runs only after Kafka confirms persistence.
- If Kafka is unreachable or times out, `OutboxPublisher` catches the exception and `OutboxResultService.recordFailure(...)` schedules exponential backoff while keeping the row `PENDING`.

---

## 4. Consumer, Consumer Groups & Manual Offsets

[`DeliveryKafkaConsumer`](../../src/main/java/com/hookflow/messaging/consumer/DeliveryKafkaConsumer.java) uses:

- **Consumer group**: `hookflow-delivery-workers` (`concurrency = 3`, matching 3 partitions).
- **Manual offset commit**: `ENABLE_AUTO_COMMIT_CONFIG = false` with `AckMode.MANUAL_IMMEDIATE`.
- **Atomic claim from PostgreSQL**: `DeliveryClaimService.claimPendingDeliveryById(deliveryId)` runs `FOR UPDATE SKIP LOCKED` on `status = 'PENDING'` and due `next_attempt_at`.
  - If the delivery was already claimed, delivered, or failed (duplicate Kafka message), `Optional.empty()` is returned, HTTP delivery is skipped, and the offset is acknowledged cleanly.
  - Otherwise, `DeliveryWorker.processDelivery(...)` sends the HTTP request outside any DB transaction and persists the `DeliveryAttempt` + updated `Delivery` state before `acknowledgment.acknowledge()` commits the offset.

---

## 5. Error Handling, Retries & Recovery Considerations

1. **Poison-pill protection**: `ErrorHandlingDeserializer` prevents a malformed JSON payload from crashing the consumer poll loop infinitely.
2. **Consumer retry vs. webhook retry**:
   - **Webhook HTTP errors (500, 503, 429, timeout)** are **not** thrown back to Kafka's error handler; they are recorded in `DeliveryAttemptService.markFailed(...)`, which schedules `deliveries.next_attempt_at`, and the Kafka offset is acknowledged.
   - **Infrastructure/transient exceptions** (e.g., temporary PostgreSQL failure while claiming/saving) do **not** call `acknowledgment.acknowledge()` and are retried by `DefaultErrorHandler` (`FixedBackOff`: `1000ms`, max `2` retries).
   - `DeserializationException` and `IllegalArgumentException` are marked non-retryable so they go straight to the recoverer log instead of retrying.
3. **Scheduled retry handling**: When `hookflow.kafka.enabled=true`, `DeliveryWorker`'s `@Scheduled` loop runs `claimDueRetries(...)` (`next_attempt_at IS NOT NULL AND next_attempt_at <= :now`), so initial deliveries always flow through `Outbox -> Kafka -> DeliveryKafkaConsumer` without race conditions while scheduled retries continue executing.
