# HookFlow — Module 3.5: Worker Coordination & Lease Recovery

## 1. Purpose

In Module 3.4, Kafka consumers (`hookflow-delivery-workers`) and scheduled retry workers claim deliveries from PostgreSQL. However, distributed workers face two coordination risks:

1. **Concurrent execution**: Two workers (or duplicate Kafka messages + retry pollers) trying to deliver the same `Delivery` simultaneously.
2. **Abandoned work**: A worker crashes (`kill -9`, OOM, node restart) *after* marking `deliveries.status = 'PROCESSING'` and/or inserting an `IN_PROGRESS` `delivery_attempts` row—leaving the delivery stuck forever.

Module 3.5 solves both using **atomic database claims**, **time-bounded worker leases**, **lease fencing tokens**, and **automated lease recovery**.

---

## 2. Database Changes (`V8__add_delivery_worker_leases.sql`)

Added to `deliveries`:

| Column | Type | Purpose |
|---|---|---|
| `lease_token` | `UUID` | Unique fencing token assigned per claim |
| `lease_expires_at` | `TIMESTAMPTZ` | Deadline after which an unfinished claim is considered abandoned |
| `claimed_by` | `VARCHAR(100)` | Worker thread/instance identifier for debugging |

Partial index for fast recovery scans:

```sql
CREATE INDEX idx_deliveries_expired_lease
    ON deliveries (lease_expires_at, id)
    WHERE status = 'PROCESSING' AND lease_expires_at IS NOT NULL;
```

---

## 3. How Multiple Workers Avoid Concurrent Processing

```text
Worker A (Kafka Thread 0)                 Worker B (Duplicate Kafka / Retry Poller)
   |                                         |
   v                                         v
SELECT id FROM deliveries                 SELECT id FROM deliveries
WHERE id = :id AND status = 'PENDING'     WHERE id = :id AND status = 'PENDING'
FOR UPDATE SKIP LOCKED                    FOR UPDATE SKIP LOCKED
   |                                         |
   |-- Locks row & sets:                     |-- Row is locked or already PROCESSING
   |   status = PROCESSING                   |-- SKIP LOCKED returns 0 rows immediately!
   |   lease_token = T1                      v
   |   lease_expires_at = now + max(45s, timeout + 15s)   Skips HTTP & ACKs duplicate!
   v
Commits claim TX & executes HTTP
```

### Lease Duration vs. Endpoint HTTP Timeout
Webhook endpoints can configure `timeout_ms` up to `30,000 ms` (30 seconds).
`DeliveryClaimService.calculateLeaseExpiresAt` computes:

```text
leaseDuration = max(minLeaseDuration (45s), endpoint.timeoutMs + leaseBuffer (15s))
```

This guarantees a healthy slow webhook request never expires its own lease while waiting for the HTTP response.

---

## 4. Fencing Against Split-Brain (Stale Lease Tokens)

Suppose Worker A freezes (long GC pause) past `lease_expires_at`:

1. Recovery expires Worker A's lease and moves the delivery back to `PENDING`.
2. Worker B claims it with a new `leaseToken = T2`.
3. Worker A wakes up and tries to save its old HTTP result using `T1`.
4. `DeliveryExecutionService.loadClaimedDelivery(deliveryId, T1)` and `DeliveryAttemptService` (`startAttempt`, `markSucceeded`, `markFailed`) lock the `Delivery` row and verify `delivery.hasActiveLease(expectedLeaseToken)`.
5. Because `T1 != T2`, HookFlow throws `StaleDeliveryLeaseException`. `DeliveryWorker` catches it, logs a warning, and abandons the stale work without corrupting Worker B's state or `delivery_attempts`.

---

## 5. Recovery of Abandoned Work (`DeliveryLeaseRecoveryService`)

`DeliveryLeaseRecoveryScheduler` runs every `5000ms` (`hookflow.delivery.recovery.fixed-delay`) and calls `DeliveryLeaseRecoveryService.recoverExpiredLeases(batchSize)`:

1. Claims expired rows (`status = 'PROCESSING' AND lease_expires_at <= :now`) using `FOR UPDATE SKIP LOCKED` so multiple app instances can run recovery concurrently without colliding.
2. Closes any dangling `IN_PROGRESS` rows in `delivery_attempts` as `FAILED` (`"Worker lease expired before completion"`), satisfying the `chk_delivery_attempt_timestamps` database constraint.
3. Updates `deliveries`:
   - If `attempt_count == 0` (crashed before `startAttempt`): transitions `PROCESSING → PENDING` with `next_attempt_at = now` for immediate retry.
   - If `0 < attempt_count < max_attempts`: transitions `PROCESSING → PENDING` with exponential backoff `next_attempt_at`.
   - If `attempt_count >= max_attempts`: transitions `PROCESSING → FAILED` permanently.
4. Clears `lease_token`, `lease_expires_at`, and `claimed_by`.
