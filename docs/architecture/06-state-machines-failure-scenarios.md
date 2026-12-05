# HookFlow — State Machines and Failure Scenarios

## 1. Purpose

This document defines the state machines, retry behavior, failure recovery and transaction boundaries of HookFlow.

The goal is to make asynchronous webhook processing reliable in the presence of application crashes, duplicate Kafka messages, network failures and unavailable infrastructure.

## 2. Delivery state machine

| State | Meaning |
|---|---|
| PENDING | Waiting for processing |
| PROCESSING | Claimed by a worker |
| RETRY_SCHEDULED | Waiting for the next retry |
| SUCCESS | Successfully delivered |
| FAILED | Automatic delivery attempts exhausted or failure considered permanent |

Allowed transitions:

- PENDING → PROCESSING
- PROCESSING → SUCCESS
- PROCESSING → RETRY_SCHEDULED
- PROCESSING → FAILED
- RETRY_SCHEDULED → PENDING
- Expired PROCESSING → RETRY_SCHEDULED or FAILED, according to recovery policy

SUCCESS and FAILED are terminal states for the initial automatic delivery lifecycle.

## 3. Delivery attempts

One delivery can have multiple attempts.

Each attempt records an individual HTTP execution.

Attempt states:

- STARTED
- SUCCEEDED
- FAILED

Attempt history is append-only. Previous attempt results are not overwritten.

An attempt remaining STARTED after a worker crash must be treated as an uncertain outcome until recovery logic evaluates it.

## 4. Outbox state machine

Outbox states:

- PENDING
- PUBLISHED

A pending outbox record is eligible for publication.

After Kafka confirms publication, HookFlow marks the record PUBLISHED.

If publication fails, the record remains eligible for retry.

A crash after Kafka accepts a message but before PostgreSQL records PUBLISHED can cause duplicate publication.

This is expected under at-least-once publication.

## 5. Event lifecycle

Events represent immutable business events accepted from tenants.

The initial implementation does not require an event status column.

Delivery records provide the individual outcomes for each endpoint.

An aggregate event status can be calculated from associated delivery states when needed.

## 6. Retry strategy

Retryable failures include temporary network failures, timeouts and selected HTTP 5xx responses.

Permanent failures may include invalid requests and authentication or authorization errors.

The retry policy is configurable.

Exponential backoff:

delay = min(initialDelay * 2^(attempt - 1), maxDelay)

Add jitter to avoid synchronized retries.

The `deliveries.next_attempt_at` column stores the next retry time.

A Retry Scheduler identifies due deliveries and creates new outbox records.

Workers must not sleep while waiting for future retries.

## 7. Concurrent processing and leases

A delivery must be claimed using an atomic conditional database update.

Only a worker that successfully transitions PENDING to PROCESSING can begin processing.

Processing leases use:

- lease_token
- lease_expires_at

The worker must verify its lease token when updating the delivery outcome.

A recovery process identifies expired processing leases and schedules recovery according to the retry policy.

A lease prevents stale workers from overwriting newer database state, but cannot guarantee that an old external HTTP request did not reach its receiver.

## 8. Outbox concurrency

Multiple publisher instances must not claim the same outbox record concurrently.

Use PostgreSQL row locking with `FOR UPDATE SKIP LOCKED` and a lease-based claiming strategy.

Keep claim transactions short.

Perform Kafka network publication outside the database transaction.

Mark an outbox record PUBLISHED only after broker confirmation.

## 9. Failure scenarios

| Failure | Recovery |
|---|---|
| Kafka unavailable | Retain pending outbox records and retry publication |
| Publisher crashes after broker acknowledgment | Duplicate publication may occur |
| Worker crashes before HTTP | Recover expired processing lease |
| HTTP 503 | Schedule retry |
| HTTP timeout | Treat outcome as potentially ambiguous |
| Duplicate Kafka message | Conditional database claim prevents concurrent execution |
| Receiver processes request but response is lost | Retry may duplicate business processing |
| Worker crashes after saving success | Redelivered message sees terminal delivery state and skips execution |
| PostgreSQL unavailable before transaction commit | Do not acknowledge event acceptance |

## 10. Idempotency

HookFlow uses database state and conditional transitions to make duplicate queue messages safe.

However, exactly-once external HTTP execution cannot be guaranteed.

HookFlow sends a stable delivery identifier to the receiver.

The receiver should persist processed delivery IDs and avoid repeating business operations when the same identifier is received again.

## 11. Kafka acknowledgments

Producer acknowledgment means the Kafka broker confirmed message publication according to the configured producer acknowledgment policy.

Consumer offset commit means the consumer has recorded its processing position.

These are separate operations.

A consumer should not acknowledge a message before delivery outcome or durable retry handoff has been recorded.

## 12. Transaction boundaries

Database transactions should remain short.

Delivery processing:

1. Claim delivery and create attempt in a short transaction.
2. Commit.
3. Execute HTTP request outside the transaction.
4. Begin a new transaction.
5. Save attempt result and update delivery.
6. Commit.

Outbox processing:

1. Claim outbox records in a short transaction.
2. Commit.
3. Publish to Kafka.
4. Mark PUBLISHED after broker confirmation in a new transaction.

Never hold a database transaction open while waiting for external HTTP or Kafka network operations.

## 13. Core reliability principles

- PostgreSQL is the source of truth for delivery state.
- Outbox records prevent committed work from being lost before Kafka publication.
- At-least-once processing is expected.
- Duplicate messages must be safe.
- Conditional database updates prevent concurrent claims.
- Processing leases recover abandoned work.
- Receiver-side idempotency protects business operations from duplicate requests.
- Retry scheduling must not occupy worker threads.
- External network calls must happen outside database transactions.