# HookFlow — System Architecture

## 1. Architecture Overview

HookFlow follows a **Modular Monolith Architecture** built using Java and Spring Boot.

It provides reliable webhook delivery infrastructure for multiple tenants. Applications publish events to HookFlow, which identifies subscribed endpoints and delivers events asynchronously.

The system focuses on:

- Multi-tenancy and tenant isolation.
- Asynchronous event processing.
- Reliable webhook delivery.
- Retry handling and failure recovery.
- Idempotency and duplicate processing protection.
- Delivery tracking and observability.

### High-Level Architecture

```text
External Applications
        |
        | POST /api/v1/events
        v
+--------------------------------+
|          Spring Boot            |
|                                |
|  Authentication                |
|  Tenant Management             |
|  Event Management              |
|  Endpoint Management           |
|  Delivery Management           |
|  Retry Management              |
|  Outbox Management             |
+--------------------------------+
        |
        v
+-------------------+
|    PostgreSQL     |
|                   |
|  Events           |
|  Deliveries       |
|  Attempts         |
|  Outbox Events    |
|  Tenant Data      |
+-------------------+
        |
        v
+-------------------+
|  Outbox Publisher |
+-------------------+
        |
        v
+-------------------+
|      Kafka        |
|                   |
|  Delivery Jobs    |
+-------------------+
        |
        v
+-------------------+
|  Delivery Workers |
+-------------------+
        |
        | HTTP POST
        v
External Webhook Receivers
```

Redis provides supporting capabilities such as caching, rate limiting and selected coordination mechanisms.

---

## 2. Architectural Style — Modular Monolith

HookFlow initially follows a modular monolith architecture rather than immediately adopting microservices.

The application runs as one primary Spring Boot codebase, divided into independent business modules.

### Proposed Modules

| Module | Responsibility |
|---|---|
| Authentication | API key validation and authentication |
| Tenant | Tenant management and isolation |
| Endpoint | Webhook endpoint registration and subscriptions |
| Event | Event ingestion and management |
| Delivery | Delivery lifecycle management |
| Retry | Retry scheduling and policies |
| Outbox | Reliable publication of messages |
| Common | Shared utilities and configurations |

### Why Modular Monolith?

- Clear separation of business responsibilities.
- Easier development and debugging.
- Simpler deployment and infrastructure.
- Reduced distributed-system complexity.
- Easier testing and maintenance.
- Provides a foundation for future service extraction.

API handling and background workers can run as separate deployment roles from the same codebase when independent scaling becomes necessary.

---

## 3. Component Responsibilities

### 3.1 Spring Boot

Spring Boot is the primary application layer responsible for business logic and orchestration.

Responsibilities:

- Expose REST APIs.
- Authenticate tenants using API keys.
- Validate incoming events.
- Manage webhook endpoints and subscriptions.
- Create events and delivery records.
- Coordinate database transactions.
- Integrate with Kafka and Redis.
- Manage delivery and retry workflows.

Technologies:

- Spring Web
- Spring Security
- Spring Data JPA
- Spring JDBC
- Spring Transaction Management
- Spring for Apache Kafka
- Spring Data Redis
- Bean Validation
- Spring Boot Actuator

### 3.2 PostgreSQL

PostgreSQL is the primary persistent database and source of truth for HookFlow's business state.

It stores:

| Table | Responsibility |
|---|---|
| tenants | Customer organizations |
| api_keys | Hashed API credentials |
| webhook_endpoints | Registered webhook URLs |
| endpoint_subscriptions | Event subscriptions |
| events | Incoming business events |
| deliveries | Event-endpoint delivery lifecycles |
| delivery_attempts | HTTP delivery attempt history |
| outbox_events | Messages waiting for Kafka publication |

PostgreSQL provides:

- Relational data management.
- ACID transactions.
- Foreign key constraints.
- Unique constraints.
- Indexing.
- JSONB support.
- Durable delivery and event history.

### 3.3 Apache Kafka

Kafka provides asynchronous message transport between the application and delivery workers.

Responsibilities:

- Distribute delivery jobs.
- Decouple event ingestion from webhook execution.
- Support concurrent processing.
- Buffer messages during temporary processing slowdowns.
- Allow horizontal scaling of consumers.

Initial topic:

```text
hookflow.delivery.ready
```

Example message:

```json
{
  "messageId": "msg_101",
  "deliveryId": "del_101",
  "eventId": "evt_101",
  "tenantId": "tenant_1"
}
```

Kafka messages represent processing instructions. PostgreSQL remains the source of truth for delivery state.

### 3.4 Redis

Redis provides fast in-memory data access and supporting infrastructure.

Initial use cases:

- API rate limiting.
- Tenant and endpoint configuration caching.
- Selected distributed coordination mechanisms.

Redis is not the primary storage for business-critical event or delivery records.

### 3.5 Outbox Publisher

The Outbox Publisher is a background component responsible for publishing committed Outbox records to Kafka.

Responsibilities:

1. Find unpublished Outbox records.
2. Claim records for processing.
3. Publish messages to Kafka.
4. Mark successfully published records.
5. Handle publication failures and retries.

It bridges PostgreSQL and Kafka using the Transactional Outbox Pattern.

### 3.6 Delivery Workers

Delivery Workers consume delivery jobs from Kafka and perform actual webhook HTTP requests.

Responsibilities:

1. Consume Kafka messages.
2. Retrieve delivery and event information.
3. Claim delivery records safely.
4. Construct webhook HTTP requests.
5. Sign outgoing requests.
6. Send requests to external endpoints.
7. Process HTTP responses and timeouts.
8. Persist delivery attempts.
9. Update delivery status.
10. Acknowledge Kafka messages after durable processing or safe handoff.

Multiple worker instances can run concurrently to increase processing capacity.

### 3.7 External Webhook Receivers

External receivers are applications registered by tenants to receive webhook events.

Examples:

- Accounting systems.
- Notification services.
- Inventory applications.
- Analytics systems.
- Shipping applications.

Receivers should:

- Verify webhook signatures.
- Validate incoming events.
- Implement idempotent processing.
- Return appropriate HTTP responses.

---

## 4. Transactional Outbox Pattern

### Problem: Dual Writes

HookFlow needs to perform two operations:

1. Save business data in PostgreSQL.
2. Publish delivery messages to Kafka.

These operations involve independent systems and cannot be assumed to succeed atomically.

Possible failure:

- PostgreSQL succeeds.
- Kafka publication fails.
- Delivery work is not scheduled.

### Solution: Transactional Outbox

HookFlow stores business records and corresponding Outbox records in the same PostgreSQL transaction.

```sql
BEGIN;

INSERT INTO events (...);

INSERT INTO deliveries (...);

INSERT INTO outbox_events (...);

COMMIT;
```

If the transaction fails, all operations roll back.

If it succeeds, both the business records and publication instructions are durable.

The Outbox Publisher subsequently publishes messages to Kafka.

### Important Consideration

The Outbox Publisher may publish a message successfully but crash before marking it as published.

This can result in duplicate messages.

Therefore, Kafka consumers must handle duplicate processing safely.

The Outbox pattern provides reliable message publication without requiring a distributed transaction between PostgreSQL and Kafka.

---

## 5. Asynchronous Delivery Processing

Webhook delivery is performed asynchronously.

The incoming API request does not wait for every external endpoint to respond.

High-level workflow:

```text
External Application
        |
        v
Spring Boot API
        |
        v
Authenticate and Validate
        |
        v
PostgreSQL Transaction
        |
        +---- Event
        |
        +---- Deliveries
        |
        +---- Outbox Records
        |
        v
Commit Transaction
        |
        v
API Acknowledgment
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
        v
External Webhook Receivers
```

The API acknowledgment indicates that HookFlow has accepted and durably persisted the event and its delivery work, not that every external webhook has succeeded.

---

## 6. Retry Scheduling

Failed deliveries are managed independently.

HookFlow initially uses PostgreSQL to persist retry scheduling information.

Example:

```text
Delivery: del_101

Attempt 1: HTTP 503
       |
       v
RETRY_SCHEDULED
       |
       v
next_attempt_at = timestamp
       |
       v
Retry Scheduler
       |
       v
Outbox Event
       |
       v
Kafka
       |
       v
Delivery Worker
       |
       v
Next Attempt
```

Persisting retry information allows the system to recover from application restarts.

Initial retry capabilities:

- Configurable retry limits.
- Exponential backoff.
- Retryable and non-retryable failures.
- Maximum delivery age.
- Dead-letter handling.
- Manual redelivery.

---

## 7. Delivery Semantics and Idempotency

HookFlow aims to provide at-least-once webhook delivery semantics.

A message or webhook request may be processed more than once due to:

- Kafka redelivery.
- Worker crashes.
- Network timeouts.
- Missing HTTP acknowledgments.
- Outbox publisher failures.

Exactly-once execution of arbitrary external HTTP side effects cannot be guaranteed by Kafka alone.

HookFlow therefore uses:

- Stable event identifiers.
- Stable delivery identifiers.
- Durable delivery states.
- Attempt history.
- Duplicate message protection.
- Idempotency information for receivers.

External receivers should deduplicate events to avoid repeating business operations.

---

## 8. Failure Handling

| Component Failure | Expected Recovery |
|---|---|
| Spring Boot crashes before transaction commit | Database transaction rolls back |
| Spring Boot crashes after transaction commit | Event and Outbox records remain available |
| PostgreSQL unavailable | New events cannot be safely accepted |
| Kafka unavailable | Outbox records wait for publication |
| Outbox Publisher crashes | Unpublished records are processed after recovery; duplicates are possible |
| Delivery Worker crashes | Unacknowledged messages can be redelivered |
| External endpoint unavailable | Delivery is retried according to policy |
| Redis unavailable | Dependent features degrade or fail according to their safety requirements |

---

## 9. Security Considerations

HookFlow must protect both incoming and outgoing communication.

Initial security requirements:

- API key authentication.
- Secure API key storage using hashes.
- Tenant-level authorization.
- Tenant data isolation.
- Signed webhook requests using HMAC.
- HTTPS communication.
- Endpoint URL validation.
- SSRF protection.
- Request timeouts.
- Secret management.
- Sensitive data protection in logs.

---

## 10. Initial Technology Stack

| Technology | Purpose |
|---|---|
| Java | Programming language |
| Spring Boot | Backend application |
| PostgreSQL 15 | Primary database |
| Apache Kafka | Asynchronous message processing |
| Redis 6 | Cache and coordination |
| Docker Compose | Local infrastructure |
| Git and GitHub | Version control |

PostgreSQL JSONB will be used for flexible event payload storage. A separate MongoDB database is not required initially.

---

## 11. Key Architectural Decisions

| Decision | Reason |
|---|---|
| Modular Monolith | Maintain clear business boundaries without unnecessary microservice complexity |
| PostgreSQL as source of truth | Reliable relational storage and transactions |
| Kafka for asynchronous processing | Decouple ingestion and delivery |
| Redis for supporting operations | Fast caching and rate limiting |
| Transactional Outbox | Prevent loss of publication work during PostgreSQL/Kafka failures |
| PostgreSQL-based retry scheduling | Durable retry state across restarts |
| Multiple Delivery Workers | Concurrent and horizontally scalable delivery processing |
| At-least-once delivery | Practical reliability model for external HTTP delivery |

---

## 12. Architecture Scope

The initial implementation focuses on:

- Multi-tenant event ingestion.
- Endpoint registration and subscriptions.
- Asynchronous delivery.
- Transactional Outbox.
- Kafka-based worker processing.
- Retry scheduling.
- Delivery attempt tracking.
- Idempotency and duplicate handling.
- Basic monitoring and failure recovery.

Future enhancements may include:

- Independent microservice deployment.
- Advanced tenant-level rate limiting.
- Priority-based delivery.
- Advanced analytics.
- Advanced worker autoscaling.
- Additional delivery channels.

---

## 13. Architecture Principle

**PostgreSQL owns business state. Kafka transports asynchronous work. Redis supports fast temporary operations. Spring Boot coordinates the application. Outbox Publishers reliably bridge the database and message broker. Delivery Workers execute webhook requests.**

These responsibilities form the foundation of HookFlow's architecture.