# HookFlow — Module 3.6: Phase 3 Failure Recovery & Verification

## 1. Purpose

Module 3.6 verifies that HookFlow's Phase 3 architecture (**Transactional Outbox + Kafka + Lease-Fenced Workers**) survives real-world infrastructure and process failures without losing accepted events or corrupting delivery state.

---

## 2. Simulated Failure Scenarios & Recovery Mechanisms

| Scenario | What Breaks | Recovery Mechanism in HookFlow | Automated Verification |
|---|---|---|---|
| **1. Kafka Unavailable** | `KafkaOutboxMessageTransport.publish` fails or times out | `OutboxResultService.recordFailure` keeps `outbox_events` in `PENDING`, clears lease, and schedules exponential backoff (`next_attempt_at`). Once Kafka returns, `OutboxPublisher` reclaims and publishes. | `FailureRecoverySimulationTest.recoversWhenKafkaBecomesUnavailableAndLaterReturns` |
| **2. Application Restart** | App stops after DB commit or while outbox/delivery rows are mid-flight | PostgreSQL holds durable `events`, `deliveries`, and `outbox_events`. After restart, expired outbox/delivery leases are reclaimed and processed without losing accepted work. | `FailureRecoverySimulationTest.recoversPendingOutboxAndAbandonedDeliveryAfterApplicationRestart` |
| **3. Publisher Crash** | `OutboxPublisher` crashes after Kafka broker ack, before marking `PUBLISHED` | Outbox lease expires; surviving publisher re-sends to Kafka. Consumer's atomic PostgreSQL claim (`claimPendingDeliveryById`) sees the delivery was already claimed/completed and skips duplicate execution. | `FailureRecoverySimulationTest.handlesPublisherCrashAfterKafkaSendViaDuplicateSafeConsumerClaim` |
| **4. Duplicate Kafka Message** | Same `deliveryId` arrives multiple times on `hookflow.delivery.ready` | `DeliveryClaimService.claimPendingDeliveryById` (`FOR UPDATE SKIP LOCKED` on `status = 'PENDING'`) returns `Optional.empty()` for duplicates; HTTP is skipped and offset is ACKed. | `KafkaProducerConsumerIntegrationTest` |
| **5. Consumer Crash / Poison Pill** | Listener throws before `acknowledgment.acknowledge()`, or malformed JSON arrives | Manual `AckMode.MANUAL_IMMEDIATE` leaves offset uncommitted so `DefaultErrorHandler` retries transient failures; `ErrorHandlingDeserializer` skips `DeserializationException` poison pills without stalling the partition. | `FailureRecoverySimulationTest`, `KafkaFailureRecoveryIntegrationTest` |
| **6. Worker Crash Mid-HTTP** | Worker dies after marking `PROCESSING` and/or starting an `IN_PROGRESS` attempt | `DeliveryLeaseRecoveryScheduler` -> `DeliveryLeaseRecoveryService` detects `lease_expires_at <= now`, marks orphaned `IN_PROGRESS` attempts `FAILED`, and resets `deliveries` to `PENDING` (or `FAILED` if max attempts reached). Stale workers are fenced by `lease_token`. | `FailureRecoverySimulationTest.recoversFromWorkerCrashMidHttpAndCompletesOnNextAttempt` |

---

## 3. Manual Failure Drills with Docker Compose

Start infrastructure:

```bash
docker compose up -d
./mvnw spring-boot:run
```

1. **Simulate Kafka Unavailable**:
   - `docker compose stop kafka`
   - Publish an event via `POST /api/v1/events` → returns `202 Accepted`; `outbox_events` stays `PENDING` with increasing `next_attempt_at`.
   - `docker compose start kafka` → `OutboxPublisher` automatically publishes the backlog and marks rows `PUBLISHED`.
2. **Simulate Worker Crash / Lease Recovery**:
   - Inspect `deliveries` (`status`, `lease_token`, `lease_expires_at`, `claimed_by`) and `delivery_attempts` (`status`) in PostgreSQL before and after `DeliveryLeaseRecoveryScheduler` sweeps expired leases.
