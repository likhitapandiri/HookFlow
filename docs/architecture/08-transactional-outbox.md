# HookFlow — Module 3.2: Transactional Outbox Pattern

## 1. Overview

The **Transactional Outbox Pattern** eliminates the dual-write problem documented in [`07-dual-write-problem.md`](./07-dual-write-problem.md) by making PostgreSQL the single transactional commit boundary for both business state and outbound messaging work.

Instead of writing to PostgreSQL and calling Kafka directly in `POST /api/v1/events`, HookFlow persists:

1. `events` (the incoming event)
2. `deliveries` (one per matching active subscription)
3. `outbox_events` (one `delivery.ready` record per delivery)

All three inserts execute inside the **same PostgreSQL ACID transaction**.

---

## 2. Database Schema (`V7__create_outbox_events_table.sql`)

Table: `outbox_events`

| Column | Type | Purpose |
|---|---|---|
| `id` | `UUID` (PK) | Unique message/outbox identifier |
| `delivery_id` | `UUID` (FK -> `deliveries.id`) | Associated delivery record |
| `event_type` | `VARCHAR(120)` | Outbox event type (`delivery.ready`) |
| `payload` | `JSONB` | Serialized dispatch payload (`messageId`, `deliveryId`, `eventId`, `tenantId`, `eventType`) |
| `status` | `VARCHAR(20)` | `PENDING` or `PUBLISHED` |
| `publish_attempts` | `INTEGER` | Number of publish attempts made |
| `next_attempt_at` | `TIMESTAMPTZ` | Earliest time eligible for retry after a transport failure |
| `claimed_at` | `TIMESTAMPTZ` | Timestamp of the active claim |
| `lease_token` | `UUID` | Fencing token for the active publisher claim |
| `lease_expires_at` | `TIMESTAMPTZ` | Lease expiration for crashed publisher recovery |
| `published_at` | `TIMESTAMPTZ` | Timestamp when marked `PUBLISHED` |
| `last_error` | `VARCHAR(2000)` | Truncated error from the latest failed publish attempt |
| `created_at` | `TIMESTAMPTZ` | Creation timestamp |

Partial index for polling:

```sql
CREATE INDEX idx_outbox_events_pending
    ON outbox_events (next_attempt_at, created_at, id)
    WHERE status = 'PENDING';
```

---

## 3. Atomic Event Ingestion Flow

```text
POST /api/v1/events
   |
   v
EventPublishingServiceImpl.publishEvent (@Transactional)
   |-- INSERT INTO events
   |-- DeliveryCreationService.createDeliveries
         |-- INSERT INTO deliveries
         |-- OutboxDeliveryDispatchAdapter.dispatch (Propagation.MANDATORY)
               |-- INSERT INTO outbox_events (status = 'PENDING')
   v
COMMIT (all-or-nothing)
   |
   v
202 Accepted
```

`OutboxDeliveryDispatchAdapter` uses `@Transactional(propagation = Propagation.MANDATORY)` so it can never run outside an active PostgreSQL transaction.

---

## 4. Outbox Publisher & Short Transaction Boundaries

`OutboxPublisher` is deliberately **not** `@Transactional`. It separates database work from external transport I/O into three phases:

```text
[1. Short DB TX: OutboxClaimService]
    SELECT id FROM outbox_events
    WHERE status = 'PENDING'
      AND (next_attempt_at IS NULL OR next_attempt_at <= :now)
      AND (lease_expires_at IS NULL OR lease_expires_at <= :now)
    ORDER BY created_at ASC, id ASC
    LIMIT :batchSize
    FOR UPDATE SKIP LOCKED
    -> assign lease_token + lease_expires_at, increment publish_attempts
    -> COMMIT & release DB connection/locks

[2. External Transport (No DB TX held): OutboxMessageTransport]
    publish(ClaimedOutboxEvent)

[3. Short DB TX: OutboxResultService]
    - On success: verify lease_token, set status = 'PUBLISHED', published_at = now
    - On failure: verify lease_token, record last_error, set exponential backoff next_attempt_at
```

### Why Leases + Short Transactions Matter
- **No connection pool starvation**: HikariCP connections and PostgreSQL row locks are never held open during broker timeouts.
- **Multi-instance safety**: `FOR UPDATE SKIP LOCKED` prevents two publisher instances from claiming the same outbox row concurrently.
- **Crash recovery**: If a publisher crashes mid-flight, its `lease_expires_at` expires (default `30s`) and another publisher safely reclaims the row.
- **Stale lease fencing**: If a slow publisher wakes up after its lease expired, `lease_token` verification prevents it from overwriting a newer claim or published state.

---

## 5. Transport Abstraction (Ready for Module 3.4)

In Module 3.2, `OutboxPublisher` depends on `OutboxMessageTransport`:
- **Module 3.2**: `LoggingOutboxMessageTransport` logs the dispatch and marks outbox rows `PUBLISHED`, while Phase 2's `DeliveryWorker` continues processing `PENDING` deliveries.
- **Module 3.4**: Replaced by `KafkaOutboxMessageTransport` using `KafkaTemplate` to publish to `hookflow.delivery.ready`, without changing `OutboxClaimService`, `OutboxResultService`, or `OutboxDeliveryDispatchAdapter`.
