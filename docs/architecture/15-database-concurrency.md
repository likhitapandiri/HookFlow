# HookFlow — Module 4.3: Database Concurrency

## 1. Purpose

HookFlow executes concurrent API requests, outbox publishers, Kafka consumer threads, retry pollers, and lease recovery schedulers against the same PostgreSQL database. Module 4.3 documents and enforces the concurrency-control primitives that prevent lost updates, race conditions, and corrupted state.

---

## 2. Concurrency Mechanisms in HookFlow

| Mechanism | Where Used in HookFlow | What It Protects Against |
|---|---|---|
| **Optimistic Locking (`@Version`)** | `Delivery`, `OutboxEvent`, `WebhookEndpoint` (`V11__add_optimistic_locking_versions.sql`) | Silent lost updates on concurrent `PUT /api/v1/endpoints/{id}` or detached entity saves; mapped to HTTP `409 Conflict` in `GlobalExceptionHandler`. |
| **Pessimistic Locking (`SELECT ... FOR UPDATE`)** | `DeliveryRepository.findByIdForUpdate`, `OutboxEventRepository.findByIdForUpdate` | Serializes mutations on a specific row during `startAttempt`, `markSucceeded`, `markFailed`, and outbox result recording. |
| **`SELECT ... FOR UPDATE SKIP LOCKED`** | `DeliveryClaimService`, `OutboxClaimService`, `DeliveryLeaseRecoveryService` | Allows multiple workers/publishers to claim distinct batches concurrently without blocking each other or double-claiming the same row. |
| **Atomic Conditional Updates** | `DeliveryRepository.atomicClaimPendingDelivery` (`WHERE status = 'PENDING' AND version = :expectedVersion`), `EndpointSubscriptionRepository.insertIfAbsent` (`ON CONFLICT DO NOTHING`), `ProcessedMessageService.markProcessed` | Eliminates check-then-act race conditions without holding long locks. |
| **Unique Constraints** | `uq_events_tenant_idempotency_key`, `uq_delivery_event_endpoint`, `uq_delivery_attempt_number`, `uq_endpoint_event_type`, `uq_api_keys_hash`, `processed_kafka_messages` PK | Database-level safety net even if application checks race under `READ COMMITTED`. |
| **Transaction Isolation (`READ_COMMITTED`)** | Configured globally via `spring.datasource.hikari.transaction-isolation: TRANSACTION_READ_COMMITTED` | Enforces `READ_COMMITTED` once at the HikariCP pool level alongside short `@Transactional` methods + `FOR UPDATE` row locks. |

---

## 3. Why `READ_COMMITTED` + Explicit Locking Instead of `SERIALIZABLE`?

- Under `READ_COMMITTED` (PostgreSQL's default), a plain `SELECT` does **not** lock rows—so check-then-act code like `if (!exists) save()` is vulnerable to race conditions.
- Rather than raising the entire database to `SERIALIZABLE` (which causes frequent serialization aborts and retries across unrelated tenants), HookFlow uses targeted primitives per operation:
  - **Claiming queues**: `FOR UPDATE SKIP LOCKED`
  - **Single-row state updates**: `SELECT ... FOR UPDATE` + `lease_token` fencing + `@Version`
  - **Idempotent inserts**: `INSERT ... ON CONFLICT DO NOTHING` or unique-constraint catch-and-recover (`EventPublishingServiceImpl`)

---

## 4. Schema Migration (`V11__add_optimistic_locking_versions.sql`)

Adds `version BIGINT NOT NULL DEFAULT 0` to `deliveries`, `outbox_events`, and `webhook_endpoints`, mapped via JPA `@Version`.

And in [`Delivery`](../../src/main/java/com/hookflow/delivery/entity/Delivery.java), the unguarded `markFailed` helper was removed so every terminal/retry transition enforces `status == DeliveryStatus.PROCESSING`.
