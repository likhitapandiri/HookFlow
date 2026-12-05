# HookFlow — Complete Request Lifecycle

## 1. Overview

This document describes the complete lifecycle of an event inside HookFlow, from receiving an API request to delivering the webhook to external endpoints.

HookFlow processes webhook events asynchronously using PostgreSQL, the Transactional Outbox pattern, Kafka and Delivery Workers.

The system is designed to handle failures, retries, duplicate messages and independent delivery outcomes.

## 2. Example Scenario

ShopKart uses HookFlow to deliver `payment.success` events to three external systems:

1. Accounting
2. Notifications
3. Analytics

A customer completes a payment of ₹2,500.

ShopKart sends one event to HookFlow, which creates three independent delivery records.

Example event:

```json
{
  "eventType": "payment.success",
  "data": {
    "paymentId": "pay_101",
    "amount": 2500,
    "currency": "INR",
    "customerId": "cust_501"
  }
}
```

## 3. Incoming API Request

ShopKart sends:

```http
POST /api/v1/events
Authorization: Bearer hf_live_shopkart_abc123
Content-Type: application/json
Idempotency-Key: shopkart-payment-pay-101
```

The request enters the Spring Boot application through the API layer.

Logical flow:

```text
HTTP Request
     |
     v
Spring Security
     |
     v
EventController
     |
     v
EventService
     |
     v
EventRepository
```

Responsibilities:

- Receive the event.
- Authenticate the API key.
- Identify the tenant.
- Validate the event.
- Find matching webhook endpoints.
- Persist the event and delivery work.

## 4. Authentication and Tenant Identification

HookFlow extracts the API key from the Authorization header.

The key is validated against stored credentials.

API keys should be stored as hashes, not plaintext values.

Example:

| API Key | Tenant | Status |
|---|---|---|
| key_1 | tenant_1 | ACTIVE |
| key_2 | tenant_2 | ACTIVE |

After successful authentication:

```text
authenticatedTenantId = tenant_1
```

The tenant ID must come from the authenticated identity, not from an untrusted request-body field.

Every tenant-owned database operation must enforce tenant isolation.

Authentication identifies the caller.

Authorization determines whether the caller is allowed to perform the requested operation.

Invalid or inactive credentials result in `401 Unauthorized`.

## 5. Event Validation

HookFlow validates:

- Event type is present.
- Event type follows the accepted format.
- Payload is valid JSON.
- Payload size is within configured limits.
- Idempotency key satisfies the API contract.
- Tenant is allowed to publish the event.

Invalid requests receive `400 Bad Request` or an appropriate authorization/limit response.

No event or delivery records should be created for a rejected request.

## 6. Endpoint Subscription Lookup

HookFlow finds active endpoints belonging to the authenticated tenant that subscribe to the incoming event type.

Conceptual SQL:

```sql
SELECT e.*
FROM webhook_endpoints e
JOIN endpoint_subscriptions s
    ON s.endpoint_id = e.id
WHERE e.tenant_id = 'tenant_1'
  AND e.status = 'ACTIVE'
  AND s.event_type = 'payment.success';
```

For ShopKart, three matching endpoints are found.

Tenant filtering is essential to prevent cross-tenant data exposure.

If no endpoints match, HookFlow can still accept and persist the event with zero delivery records.

## 7. PostgreSQL Transaction

The following records must be created atomically:

1. One event record.
2. One delivery record per matching endpoint.
3. One Outbox record per delivery.

### 7.1 Event record

Example:

| id | tenant_id | event_type | status |
|---|---|---|---|
| evt_1001 | tenant_1 | payment.success | ACCEPTED |

### 7.2 Delivery records

| id | event_id | endpoint_id | status |
|---|---|---|---|
| del_101 | evt_1001 | ep_1 | PENDING |
| del_102 | evt_1001 | ep_2 | PENDING |
| del_103 | evt_1001 | ep_3 | PENDING |

Each endpoint has an independent delivery lifecycle.

### 7.3 Outbox records

| id | event_type | aggregate_id | status |
|---|---|---|---|
| ob_101 | delivery.ready | del_101 | PENDING |
| ob_102 | delivery.ready | del_102 | PENDING |
| ob_103 | delivery.ready | del_103 | PENDING |

### 7.4 Transaction example

```sql
BEGIN;

INSERT INTO events (...);

INSERT INTO deliveries (...);
INSERT INTO deliveries (...);
INSERT INTO deliveries (...);

INSERT INTO outbox_events (...);
INSERT INTO outbox_events (...);
INSERT INTO outbox_events (...);

COMMIT;
```

In the implementation, Spring transaction management will handle this through a transactional service method.

If any required operation fails, the transaction must roll back.

This prevents partially persisted event-processing work.

The event, its delivery records and corresponding Outbox records must commit atomically.

## 8. API Acknowledgment

HookFlow returns success only after the PostgreSQL transaction commits.

Example:

```http
HTTP/1.1 202 Accepted
```

```json
{
  "eventId": "evt_1001",
  "status": "ACCEPTED",
  "deliveriesCreated": 3,
  "message": "Event accepted for asynchronous delivery"
}
```

`202 Accepted` means the event has been accepted for asynchronous processing.

It does not mean all webhook endpoints have received the event.

The API does not wait for Kafka publication or external HTTP responses.

## 9. Transactional Outbox Publisher

The Outbox Publisher is a background process that finds unpublished Outbox records in PostgreSQL.

It claims pending records and publishes corresponding messages to Kafka.

Conceptual query:

```sql
SELECT *
FROM outbox_events
WHERE status = 'PENDING';
```

For concurrent publishers, use a safe claiming strategy such as:

```sql
SELECT *
FROM outbox_events
WHERE status = 'PENDING'
ORDER BY created_at
FOR UPDATE SKIP LOCKED
LIMIT 100;
```

The production implementation should use short claim transactions and leases rather than holding database locks during Kafka network calls.

Example Kafka message:

```json
{
  "messageId": "ob_101",
  "deliveryId": "del_101",
  "eventId": "evt_1001",
  "tenantId": "tenant_1"
}
```

Topic:

```text
hookflow.delivery.ready
```

After Kafka confirms successful publication, the Outbox record is marked `PUBLISHED`.

If publication fails, the record remains eligible for retry.

If the publisher crashes after Kafka accepts a message but before PostgreSQL is updated, the message may be published again.

Therefore, consumers must tolerate duplicate messages.

## 10. Kafka and Delivery Workers

Kafka buffers delivery jobs and distributes them among consumers in a consumer group.

Example:

```text
                 Kafka
                   |
             Consumer Group
                   |
          +--------+--------+
          |        |        |
          v        v        v
       Worker 1 Worker 2 Worker 3
```

Workers consume delivery messages.

Each message identifies a delivery through its `deliveryId`.

Workers load the required information from PostgreSQL:

- Event payload.
- Destination endpoint.
- Signing secret.
- Delivery status.
- Attempt count.
- Retry configuration.

## 11. Delivery Claiming

Before sending an HTTP request, the worker must safely claim the delivery.

Conceptual SQL:

```sql
UPDATE deliveries
SET status = 'PROCESSING'
WHERE id = 'del_101'
  AND status = 'PENDING';
```

The worker checks the number of affected rows.

- One row updated: delivery successfully claimed.
- Zero rows updated: delivery is no longer eligible or another worker has claimed it.

A production implementation must also handle expired processing leases and retry eligibility.

This prevents duplicate concurrent processing of the same delivery.

## 12. Delivery Attempts and HTTP Requests

Before sending the request, the worker creates an attempt record.

Example:

| id | delivery_id | attempt_number | status |
|---|---|---|---|
| att_101 | del_101 | 1 | IN_PROGRESS |

The worker constructs an HTTP POST request.

Example:

```http
POST /webhooks
Content-Type: application/json
X-HookFlow-Event-Id: evt_1001
X-HookFlow-Delivery-Id: del_101
X-HookFlow-Signature: sha256=...
```

The signature is generated using the endpoint's signing secret and a defined signing format.

The receiver can verify the signature to ensure payload authenticity and integrity.

The worker uses configured connection and response timeouts.

Important: Do not keep a PostgreSQL transaction open while waiting for an external HTTP request.

Persist state transitions in short transactions and perform network calls outside those transactions.

## 13. External Webhook Response Handling

Each delivery is processed independently.

### Successful response

If the receiver returns HTTP 200:

- Mark the attempt as SUCCESS.
- Store the HTTP response information.
- Mark the delivery as SUCCESS.

### Retryable failure

If the receiver returns HTTP 503:

- Mark the attempt as FAILED.
- Record the HTTP status and error details.
- Calculate the next retry time.
- Mark the delivery as RETRY_SCHEDULED.

### Permanent failure

For non-retryable responses or exhausted retry limits:

- Mark the delivery as FAILED or DEAD, according to the defined terminal-state policy.
- Preserve the attempt history.

A failed endpoint must not prevent other endpoints from succeeding.

## 14. Retry Scheduling

HookFlow stores the next retry time in PostgreSQL.

Example:

```text
delivery_id: del_102
status: RETRY_SCHEDULED
attempt_count: 1
next_attempt_at: 10:00:30
```

The Retry Scheduler identifies due deliveries.

Conceptual query:

```sql
SELECT *
FROM deliveries
WHERE status = 'RETRY_SCHEDULED'
  AND next_attempt_at <= CURRENT_TIMESTAMP;
```

The scheduler safely claims due records and creates new Outbox records.

The Outbox Publisher sends the new delivery job to Kafka.

The Delivery Worker processes the next attempt.

Retries should use a configurable exponential backoff policy, maximum attempt count and retryable/non-retryable error classification.

Workers should not sleep while waiting for the next retry time.

## 15. Independent Delivery Lifecycle

One event can have multiple independent delivery outcomes.

Example:

| Endpoint | Status |
|---|---|
| Accounting | SUCCESS |
| Notifications | RETRY_SCHEDULED |
| Analytics | SUCCESS |

The event remains accepted even if one endpoint fails.

The aggregate event status should be derived according to explicit event lifecycle rules.

## 16. Three Different Acknowledgments

These acknowledgments have different meanings.

| Acknowledgment | Meaning |
|---|---|
| API acknowledgment | HookFlow accepted and persisted the event and delivery work |
| Kafka acknowledgment | Kafka accepted the published message |
| Webhook acknowledgment | External endpoint returned an HTTP response |

A `202 Accepted` response does not mean the external endpoint received the webhook.

A Kafka broker acknowledgment does not mean a worker completed delivery.

An HTTP 200 response does not mean HookFlow has already persisted the successful delivery status.

## 17. Failure Handling and Recovery

### 17.1 PostgreSQL transaction fails

The transaction rolls back.

No partially created event, delivery or Outbox records remain.

### 17.2 Application crashes after database commit

Event, delivery and Outbox records remain persisted.

The Outbox Publisher can process pending records after recovery.

The client may retry if it did not receive the API response. API-level idempotency prevents creating a duplicate logical event.

### 17.3 Outbox Publisher crashes

A message may already exist in Kafka while its Outbox record still appears pending.

The publisher may publish it again.

Consumers must be duplicate-safe.

### 17.4 Kafka becomes unavailable

Outbox records remain pending in PostgreSQL.

The publisher retries after Kafka becomes available.

Monitor Outbox backlog and database capacity.

### 17.5 Delivery Worker crashes before sending HTTP

The delivery may remain PROCESSING.

Use a processing lease and recovery mechanism to identify abandoned deliveries and make them eligible for safe reprocessing.

### 17.6 Worker crashes after sending HTTP

The external receiver may have processed the request even though HookFlow did not persist SUCCESS.

HookFlow cannot know with certainty whether the external side effect happened.

A retry may cause duplicate delivery.

Use stable event IDs and receiver-side idempotency.

### 17.7 External endpoint unavailable

Record the failed attempt and schedule a retry if the failure is retryable.

Other deliveries continue independently.

## 18. Idempotency and Delivery Guarantees

HookFlow aims for at-least-once webhook delivery.

It does not guarantee exactly-once external HTTP execution.

Potential duplicate sources include:

- Client retries after a lost API response.
- Outbox Publisher crashes after Kafka publication.
- Kafka redelivers an unacknowledged message.
- Worker crashes after the receiver processes the request.

Protection mechanisms:

1. Tenant-scoped API idempotency keys.
2. Unique database constraints.
3. Stable event and delivery IDs.
4. Safe conditional delivery claiming.
5. Processing leases and recovery.
6. Receiver-side idempotency.

The receiving application should deduplicate events using a stable identifier such as the HookFlow event ID or delivery ID, according to its business semantics.

## 19. End-to-End Lifecycle Summary

```text
ShopKart
   |
   | POST /api/v1/events
   v
Spring Boot API
   |
   | Authentication + Validation
   v
PostgreSQL Transaction
   |
   | Event + Deliveries + Outbox
   v
202 Accepted
   |
   v
Outbox Publisher
   |
   v
Kafka
   |
   v
Delivery Workers
   |
   | Claim delivery
   | Create attempt
   | Send HTTP request
   v
External Webhook Receivers
   |
   | HTTP response
   v
PostgreSQL
   |
   | Persist attempt and delivery status
   v
Success / Retry / Terminal Failure
```

## 20. Key Architecture Principles

1. PostgreSQL is the source of truth for event and delivery state.
2. Event, delivery and Outbox records are committed atomically.
3. Kafka handles asynchronous job distribution.
4. Outbox publication is retryable and duplicate-tolerant.
5. Delivery workers claim jobs safely.
6. External HTTP requests happen outside database transactions.
7. Every delivery has its own lifecycle and attempt history.
8. Retries are scheduled durably in PostgreSQL.
9. Idempotency is required at API and receiver boundaries.
10. At-least-once delivery is preferred over an unrealistic exactly-once HTTP guarantee.
11. Tenant isolation must be enforced throughout the lifecycle.
12. Failures must be recoverable without losing accepted work.
