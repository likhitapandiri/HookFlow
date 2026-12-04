# HookFlow — Reliable Webhook Orchestration Platform

**HookFlow** is a multi-tenant webhook delivery platform built using Java and Spring Boot. It enables applications to reliably publish events and deliver them asynchronously to external webhook endpoints.

The platform focuses on reliable event processing, asynchronous communication, retry mechanisms, idempotency, distributed worker coordination, tenant isolation and failure recovery.

> Project status: Under development

---

## 1. Problem Statement

Modern applications frequently need to notify external systems when business events occur.

Examples:
- Payment completed.
- Order placed.
- User registered.
- Subscription expired.
- Shipment dispatched.

Applications commonly implement their own webhook delivery mechanisms. However, external systems can become unavailable, requests can time out, network failures can occur, and duplicate deliveries can happen.

HookFlow aims to centralize these responsibilities.

Instead of every application independently implementing delivery reliability, HookFlow provides a platform that accepts events, persists them, schedules deliveries, retries failures and tracks delivery history.

## 2. Planned Features

### Core Features
- Multi-tenant architecture.
- Secure API key authentication.
- Webhook endpoint registration and management.
- Event publishing and persistent storage.
- Event subscription management.
- Asynchronous webhook delivery.
- Delivery attempt tracking.
- Transactional outbox pattern.
- Kafka-based event processing.
- Configurable retry policies.
- Exponential backoff with jitter.
- Idempotent event publishing.
- Dead-letter management.
- Manual event replay.
- Tenant-level rate limiting.
- HMAC-SHA256 webhook signatures.

### Reliability and Operational Features
- Concurrent delivery workers.
- Duplicate message handling.
- Worker crash recovery.
- Persistent retry scheduling.
- Endpoint timeout management.
- Tenant isolation.
- Failure tracking and observability.

*Features will be marked complete as they are implemented and tested.*

## 3. Architecture

Planned Architecture.

### High-Level Workflow

1. A tenant application publishes an event through the REST API.
2. HookFlow authenticates the tenant and validates the request.
3. The event is stored in PostgreSQL.
4. Matching webhook endpoints are identified.
5. Delivery records and outbox records are created in the same database transaction.
6. The outbox publisher publishes delivery messages to Kafka.
7. Kafka consumers process delivery messages.
8. Workers send HTTP requests to external webhook endpoints.
9. Delivery attempts and responses are persisted.
10. Failed deliveries are scheduled for retry or moved to the dead-letter state.

### Architecture Diagram

```text
       Tenant Application
               |
               v
        Spring Boot API
               |
       Authentication
        & Validation
               |
               v
          PostgreSQL
       (Events + Deliveries)
               |
       Transactional Outbox
               |
               v
        Outbox Publisher
               |
               v
             Kafka
               |
         Kafka Consumers
               |
               v
        Delivery Workers
               |
          HTTP POST
               |
               v
       External Webhooks
               |
       Response / Failure
               |
               v
        Delivery Tracking
               |
        Retry / Dead Letter
```

PostgreSQL is the primary source of truth for application and delivery state. Kafka is used for asynchronous message transport.

## 4. Technology Stack

| Technology | Purpose |
|---|---|
| Java 21 | Backend programming language |
| Spring Boot 3.x | Backend framework |
| Spring Security | Authentication and authorization |
| Spring Data JPA / JDBC | Database access |
| PostgreSQL | Primary relational database |
| Apache Kafka | Asynchronous processing |
| Redis | Distributed rate limiting |
| Flyway | Database migrations |
| Maven | Build management |
| Docker Compose | Local infrastructure |
| JUnit 5 | Unit and integration testing |
| Mockito | Dependency mocking |
| Testcontainers | Infrastructure integration testing |
| Prometheus | Metrics collection |
| Grafana | Monitoring dashboards |
| OpenTelemetry | Distributed tracing |

## 5. Core Modules

| Module | Responsibility |
|---|---|
| Tenant Management | Tenant registration and API key management |
| Endpoint Management | Webhook registration and subscriptions |
| Event Publishing | Event acceptance and persistence |
| Transactional Outbox | Reliable database-to-Kafka publishing |
| Delivery Engine | Asynchronous HTTP webhook delivery |
| Retry Engine | Failure classification and retry scheduling |
| Dead Letter Management | Handling exhausted deliveries |
| Event Replay | Manual recovery of failed deliveries |
| Rate Limiting | Tenant and endpoint workload control |
| Monitoring and Analytics | Delivery metrics and system observability |

## 6. Database Design

The initial database schema includes:

- `tenants`
- `api_keys`
- `webhook_endpoints`
- `endpoint_subscriptions`
- `events`
- `deliveries`
- `delivery_attempts`
- `outbox_events`

PostgreSQL is used as the durable source of truth.

Event payloads are stored using JSONB.

Database design focuses on:
- Transaction consistency.
- Unique constraints and idempotency.
- Efficient indexing.
- Concurrent delivery claiming.
- Row-level locking.
- Query optimization.
- Tenant-scoped data access.

## 7. Reliability Engineering

A major objective of HookFlow is handling real-world distributed system failures.

The system is designed to address scenarios such as:

- External webhook endpoint unavailable.
- Network timeout or connection failure.
- Duplicate Kafka messages.
- Multiple workers attempting to process the same delivery.
- Application crash after database commit.
- Worker crash during delivery.
- HTTP 429 rate-limit responses.
- Recovery after extended endpoint downtime.

### Delivery Guarantee

HookFlow is designed around **at-least-once delivery model**.

A webhook may be delivered more than once, particularly when a receiver processes a request but its response is lost.

Stable event and delivery identifiers allow receiving applications to implement their own idempotency mechanisms.

Exactly-once execution of arbitrary external business operations cannot be guaranteed by HookFlow alone.

## 8. Security

Security considerations include:

- Hashed API keys.
- Encrypted webhook signing secrets.
- HMAC-SHA256 request signatures.
- Tenant-level authorization.
- Administrative role-based access.
- Request validation and size limits.
- Rate limiting.
- Audit logging.
- Server-Side Request Forgery (SSRF) protection for outbound webhook requests.

## 9. Running Locally

### Prerequisites

- Java 21
- Maven
- Docker
- Docker Compose

### Clone the repository

```bash
git clone <repository-url>
cd hookflow
```

### Start infrastructure

```bash
docker compose up -d
```

### Run the application

```bash
./mvnw spring-boot:run
```

The exact configuration and commands will be updated as the project implementation progresses.

## 10. Testing Strategy

Planned Testing Strategy.

**Unit Testing**
- Retry calculation.
- Idempotency logic.
- Event validation.
- HMAC signature generation.
- Delivery state transitions.

**Integration Testing**
- PostgreSQL transactions.
- Outbox publishing.
- Kafka producer and consumer integration.
- Delivery processing.
- Retry scheduling.
- Duplicate message handling.

**Failure Testing**

A mock webhook receiver will simulate:
- HTTP 200 success.
- HTTP 500 and 503 errors.
- HTTP 429 responses.
- Delayed responses.
- Connection timeouts.
- Connection failures.
- Lost responses.

## 11. Implementation Roadmap

- [ ] Phase 0 — System design and architecture.
- [ ] Phase 1 — Foundation and tenant management.
- [ ] Phase 2 — Event publishing and basic delivery.
- [ ] Phase 3 — Transactional outbox and Kafka.
- [ ] Phase 4 — Idempotency and duplicate protection.
- [ ] Phase 5 — Retry, dead-letter and replay.
- [ ] Phase 6 — Security and observability.
- [ ] Phase 7 — Performance and production readiness.

## 12. Engineering Goals

The project aims to demonstrate practical backend engineering skills in:

- Java and Spring Boot.
- Relational database design and transactions.
- SQL indexing and query optimization.
- Kafka-based asynchronous processing.
- Distributed concurrency control.
- Idempotency and eventual consistency.
- Retry and failure recovery patterns.
- Redis-based distributed rate limiting.
- Secure API and webhook design.
- Integration testing and observability.

---

**HookFlow is a learning and portfolio project focused on building a reliable, failure-aware backend system using production-oriented engineering practices.**
