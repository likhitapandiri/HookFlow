# HookFlow — Module 4.2: Kafka Duplicate Handling

## 1. Why Kafka Consumers Receive Duplicate Messages

Under **at-least-once** delivery semantics, HookFlow must assume any Kafka message can arrive more than once:

1. **Outbox Publisher crash / lease expiry**: `OutboxPublisher` sends `messageId` to Kafka, crashes before marking `outbox_events.status = 'PUBLISHED'`, and re-publishes the same `messageId`.
2. **Consumer crash before offset commit**: `DeliveryKafkaConsumer` finishes HTTP delivery and saves PostgreSQL state, then crashes before `acknowledgment.acknowledge()` commits the offset. Kafka redelivers the message on restart or rebalance.
3. **Consumer rebalance**: Slow webhooks or network blips exceed `max.poll.interval.ms` / `session.timeout.ms`, triggering partition reassignment and redelivery of uncommitted offsets.

---

## 2. Two-Layer Duplicate Protection in HookFlow

Module 4.2 combines **message-level deduplication** (`processed_kafka_messages`) with **delivery-level atomic claims** (`deliveries`):

```text
Kafka Record (messageId, deliveryId, topic, partition, offset)
   |
   v
[Layer 1: ProcessedMessageService.isAlreadyProcessed(messageId)]
   |-- true  -> Duplicate/redelivered messageId -> Log, ACK offset, SKIP DB claim & HTTP
   |
   v false
[Layer 2: DeliveryClaimService.claimPendingDeliveryById(deliveryId)]
   |-- empty -> Delivery already PROCESSING / DELIVERED / FAILED / future retry
   |            -> Log, ACK offset, SKIP HTTP
   |
   v claimed
[Execute DeliveryWorker.processDelivery(claimed)]
   |-- false / exception -> Throw without marking processed & WITHOUT ACK (Kafka retries)
   |
   v true
[ProcessedMessageService.markProcessed(...) (INSERT ... ON CONFLICT DO NOTHING)]
   |
   v
[acknowledgment.acknowledge()] (Commit Kafka offset)
```

---

## 3. Database Table (`V10__create_processed_kafka_messages_table.sql`)

| Column | Type | Purpose |
|---|---|---|
| `message_id` | `UUID` (PK) | Unique outbox/Kafka message identifier |
| `delivery_id` | `UUID` | Associated delivery |
| `consumer_group` | `VARCHAR(120)` | Consumer group (`hookflow-delivery-workers`) |
| `topic` | `VARCHAR(200)` | Source Kafka topic |
| `partition_id` | `INTEGER` | Kafka partition number |
| `offset_value` | `BIGINT` | Kafka record offset |
| `processed_at` | `TIMESTAMPTZ` | Completion timestamp |

### Why `markProcessed` Runs AFTER `processDelivery` (Not Before)
- If `message_id` were inserted *before* HTTP delivery and the consumer crashed mid-flight, a Kafka redelivery would see `message_id` in `processed_kafka_messages` and silently drop an unfinished delivery.
- Inserting **after** `processDelivery` completes (via atomic PostgreSQL `INSERT ... ON CONFLICT (message_id) DO NOTHING`) ensures:
  - A crash *during* execution leaves `message_id` absent and offset uncommitted → Kafka retries.
  - A crash *after* execution and *before* `acknowledge()` leaves `message_id` present → Kafka redelivery hits Layer 1, skips work safely, and commits the offset.
  - A stale duplicate `message_id` arriving later during a subsequent retry attempt is also caught by Layer 1 instead of triggering an early retry.
