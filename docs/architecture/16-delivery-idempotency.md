# HookFlow — Module 4.4: Delivery Idempotency

## 1. Internal Delivery Idempotency vs. External Receiver Idempotency

HookFlow enforces **two distinct boundaries**:

1. **Internal HookFlow Idempotency (Guaranteed by HookFlow + PostgreSQL)**:
   - Multiple workers cannot claim the same eligible delivery simultaneously (`FOR UPDATE SKIP LOCKED`, `lease_token` fencing, `@Version`, and `atomicClaimPendingDelivery`).
   - Duplicate Kafka messages do not create new `deliveries` rows (consumers only claim existing `deliveries` by `deliveryId`, and `processed_kafka_messages` + `uq_delivery_event_endpoint` prevent duplication).
   - Completed deliveries (`DELIVERED` and `FAILED`) are immutable (`Delivery.isTerminal()` + `ensureNotTerminal()`).
   - Attempt numbers (`1, 2, ...`) stay strictly sequential (`SELECT ... FOR UPDATE` in `DeliveryAttemptService` + `uq_delivery_attempt_number`).

2. **External Receiver Idempotency (Requires Receiver Cooperation)**:
   - Under at-least-once HTTP delivery, an external endpoint may still receive the same webhook more than once—for example, when the receiver processes the HTTP POST and commits its own database, then crashes or drops the TCP connection before HookFlow receives `HTTP 200`.
   - HookFlow cannot observe whether the receiver processed a timed-out request, so HookFlow retries safely and includes stable idempotency headers on every attempt:

```http
POST /webhook HTTP/1.1
Content-Type: application/json
X-HookFlow-Event-Id: <event-uuid>
X-HookFlow-Event-Type: payment.success
X-HookFlow-Delivery-Id: <stable-delivery-uuid>
X-HookFlow-Attempt: 1
```

### How Receivers Deduplicate
- `X-HookFlow-Delivery-Id` stays **identical** across all retry attempts for the same `(event, endpoint)` delivery.
- `X-HookFlow-Attempt` increments (`1`, `2`, ...) for diagnostic visibility.
- Receivers store `X-HookFlow-Delivery-Id` in a unique-indexed table (`INSERT INTO processed_webhooks(delivery_id) ON CONFLICT DO NOTHING`) inside their business transaction so duplicate deliveries never repeat payments, emails, or inventory updates.
