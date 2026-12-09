# HookFlow — Module 3.1: Why Direct Database-to-Kafka Publishing Is Dangerous (The Dual-Write Problem)

## 1. Purpose

Before introducing **PostgreSQL-backed Transactional Outbox** (Module 3.2) and **Apache Kafka** (Modules 3.3–3.4), we must understand why an application **cannot** reliably update PostgreSQL and publish to Kafka directly in the same request path.

This issue is known in distributed systems as the **Dual-Write Problem**.

---

## 2. Current Phase 2 Baseline vs. Naive Kafka Approach

In Phase 2, HookFlow avoids dual writes because **everything happens in one PostgreSQL database**:

```text
POST /api/v1/events
   |
   v
[ Single PostgreSQL Transaction ]
   |-- INSERT INTO events
   |-- INSERT INTO deliveries (status = 'PENDING')
   v
COMMIT
   |
   v
DeliveryWorker (@Scheduled polling PostgreSQL)
```

Because `events` and `deliveries` live in the **same PostgreSQL instance**, ACID transactions guarantee **all-or-nothing** atomicity.

When moving to Kafka for asynchronous processing, a naive implementation tries to write to **two independent systems** (PostgreSQL and Kafka) during `POST /api/v1/events`:

```text
POST /api/v1/events
   |
   +--> 1. Write Event + Deliveries to PostgreSQL
   +--> 2. Publish "delivery.ready" message to Kafka
```

PostgreSQL and Kafka do **not** share a single transaction. If either operation fails or the application crashes between them, the two systems fall out of sync.

---

## 3. Why Not Two-Phase Commit (2PC / XA)?

- Apache Kafka does **not** participate in distributed XA/2PC transactions alongside PostgreSQL.
- Even when supported between databases, 2PC introduces blocking locks, coordinator single points of failure, and severe latency/throughput penalties.
- Therefore, modern event-driven backends solve dual writes using **local ACID transactions + asynchronous outbox/CDC**, not distributed 2PC.

---

## 4. The Four Failure Scenarios of Direct Dual Writes

### Scenario A — Save to PostgreSQL First, Publish to Kafka After Commit

```java
// Anti-pattern: DB commits first, then publish to Kafka
@Transactional
public UUID publishEvent(...) {
    eventRepository.save(event);
    deliveryRepository.saveAll(deliveries);
    // DB transaction commits here
}

// Outside transaction (or in @TransactionalEventListener(AFTER_COMMIT))
kafkaTemplate.send("hookflow.delivery.ready", message); // <-- What if this fails?
```

**What goes wrong if the app crashes or Kafka is unavailable right after DB commit?**

1. PostgreSQL has committed the `events` and `deliveries` rows (`status = 'PENDING'`).
2. `kafkaTemplate.send(...)` throws a network/broker exception, or the JVM process is killed (`OOMKilled`, deploy restart, power loss) between commit and Kafka ack.
3. Result: **Lost Delivery** — the tenant received `202 Accepted` (or a failed request after data was already saved), the rows sit in PostgreSQL, and **no Kafka message exists**. Unless a database sweep exists, the webhook is never delivered.

---

### Scenario B — Publish to Kafka First, Save to PostgreSQL Second

```java
// Anti-pattern: Publish to Kafka first, then write to DB
kafkaTemplate.send("hookflow.delivery.ready", message).get();
eventRepository.save(event);
deliveryRepository.saveAll(deliveries); // <-- What if DB fails or rolls back?
```

**What goes wrong?**

1. Kafka accepts and persists the message.
2. PostgreSQL rejects the insert (constraint violation, deadlock, connection pool exhaustion, DB failover) or the application crashes before `COMMIT`.
3. Result: **Phantom Message** — a Delivery Worker consumes `deliveryId` from Kafka, queries PostgreSQL, and **cannot find the delivery** (`IllegalStateException: Delivery does not exist`).

---

### Scenario C — Publish to Kafka Inside the PostgreSQL `@Transactional` Method

```java
// Anti-pattern: Network call to Kafka inside an open DB transaction
@Transactional
public void createDeliveries(Event event) {
    List<Delivery> saved = deliveryRepository.saveAll(deliveries);
    kafkaTemplate.send("hookflow.delivery.ready", message).get(); // <-- Holding DB TX open!
}
```

**What goes wrong?**

There are **two** severe bugs here:

1. **If Kafka succeeds, and then `COMMIT` fails** (e.g., deferred constraint check, serialization/connection drop at commit time, or a later statement in the transaction throws):
   - PostgreSQL **rolls back** the `Event` and `Delivery` rows.
   - Kafka **cannot roll back** an already-sent message.
   - Result: **Phantom Message** in Kafka for rolled-back DB rows.
2. **If Kafka is slow or temporarily unreachable**:
   - Every incoming API request holds a **HikariCP database connection** and row locks open while waiting on Kafka network timeouts.
   - This quickly exhausts the PostgreSQL connection pool (`HookFlowHikariPool`) and takes down the entire API.
   - Worse, if Kafka throws, the DB transaction rolls back and `POST /api/v1/events` returns `500` even though PostgreSQL is completely healthy (**tight availability coupling**).

---

### Scenario D — Partial Batch Failure

One incoming event can match **multiple** subscribed endpoints (e.g., Accounting, Notifications, Analytics).

```text
deliveries saved: [del_1, del_2, del_3]
kafka send(del_1) -> OK
kafka send(del_2) -> OK
kafka send(del_3) -> TIMEOUT / CRASH
```

Now `del_1` and `del_2` are in Kafka while `del_3` is stranded in PostgreSQL with no easy way to know which subset succeeded.

---

## 5. Failure Matrix Summary

| Strategy | Failure Point | Resulting Inconsistency | Impact |
|---|---|---|---|
| DB Commit -> Kafka Publish | Crash or Kafka down after commit | **Lost message** | Webhook never delivered despite `202 Accepted` |
| Kafka Publish -> DB Commit | DB error or crash before commit | **Phantom message** | Worker receives non-existent `deliveryId` |
| Kafka Publish inside DB TX (sync) | Commit fails after Kafka send | **Phantom message** | Rolled-back event still triggers worker lookups |
| Kafka Publish inside DB TX (sync) | Kafka latency or outage | **Pool exhaustion & API 500s** | Kafka outage breaks event ingestion |
| Batch loop `send()` per delivery | Crash mid-loop | **Partial fan-out** | Some endpoints notified, others silently dropped |

---

## 6. How HookFlow Prepares for the Solution (Module 3.1 -> Module 3.2)

In **Module 3.1**, we introduce an explicit dispatch boundary inside the delivery module without enabling direct Kafka dual writes:

- `DeliveryDispatchPayload`: The immutable message contract (`deliveryId`, `eventId`, `tenantId`, `eventType`, `createdAt`) representing work to be dispatched.
- `DeliveryDispatchPort`: The application port called by `DeliveryCreationService` after creating `Delivery` rows.
- `DatabasePollingDeliveryDispatchAdapter`: The active Phase 2 / Module 3.1 adapter. Instead of performing an unsafe direct broker write, it delegates dispatch responsibility to the existing PostgreSQL-backed `DeliveryWorker` (`FOR UPDATE SKIP LOCKED`) until **Module 3.2** replaces/backs this boundary with the **Transactional Outbox** (`outbox_events` table written in the **same** PostgreSQL transaction).

In **Module 3.2**, `OutboxEventService` will write `outbox_events` rows inside the same PostgreSQL transaction as `events` and `deliveries`, eliminating all four dual-write failure scenarios above.
