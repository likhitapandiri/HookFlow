# HookFlow — Database Design

## 1. Overview

HookFlow uses PostgreSQL 15 as its primary source of truth.

The database stores tenant information, API credentials, webhook endpoints, subscriptions, events, delivery operations, delivery attempt history and outbox messages.

The design focuses on:

- Referential integrity
- Multi-tenant data isolation
- Idempotent event ingestion
- Reliable asynchronous processing
- Delivery history and auditability
- Efficient querying and indexing

## 2. Tables

| Table | Responsibility |
|---|---|
| `tenants` | Organizations using HookFlow |
| `api_keys` | Tenant authentication credentials |
| `webhook_endpoints` | External webhook destinations |
| `endpoint_subscriptions` | Event types subscribed to by endpoints |
| `events` | Business events accepted from tenants |
| `deliveries` | Delivery operation for one event and endpoint |
| `delivery_attempts` | Individual HTTP execution history |
| `outbox_events` | Durable messages awaiting Kafka publication |

## 3. Relationships

- One tenant has many API keys.
- One tenant has many webhook endpoints.
- One tenant publishes many events.
- One endpoint has many subscriptions.
- One endpoint can subscribe to many event types.
- One event can create many deliveries.
- One endpoint can receive many deliveries.
- One delivery has many delivery attempts.
- One delivery can generate multiple outbox messages.

The `endpoint_subscriptions` table represents the relationship between endpoints and event types.

The `deliveries` table connects events to endpoints.

One event plus one endpoint represents one delivery operation.

## 4. Entity Relationship Diagram

```mermaid
erDiagram
    TENANTS ||--o{ API_KEYS : owns
    TENANTS ||--o{ WEBHOOK_ENDPOINTS : owns
    TENANTS ||--o{ EVENTS : publishes
    TENANTS ||--o{ ENDPOINT_SUBSCRIPTIONS : owns
    TENANTS ||--o{ DELIVERIES : owns

    WEBHOOK_ENDPOINTS ||--o{ ENDPOINT_SUBSCRIPTIONS : has
    EVENTS ||--o{ DELIVERIES : creates
    WEBHOOK_ENDPOINTS ||--o{ DELIVERIES : receives
    DELIVERIES ||--o{ DELIVERY_ATTEMPTS : records
    DELIVERIES ||--o{ OUTBOX_EVENTS : generates
```

## 5. Primary and foreign keys

Every table uses a UUID primary key.

Foreign keys enforce valid relationships between records.

For tenant-owned tables, use composite uniqueness on `(tenant_id, id)` where needed to support composite foreign keys.

For example:

- `deliveries(tenant_id, event_id)` references `events(tenant_id, id)`.
- `deliveries(tenant_id, endpoint_id)` references `webhook_endpoints(tenant_id, id)`.
- `endpoint_subscriptions(tenant_id, endpoint_id)` references `webhook_endpoints(tenant_id, id)`.

These constraints prevent records belonging to different tenants from being connected accidentally.

## 6. Important unique constraints

| Table | Constraint |
|---|---|
| `api_keys` | Unique `key_hash` |
| `endpoint_subscriptions` | Unique `(tenant_id, endpoint_id, event_type)` |
| `events` | Unique `(tenant_id, idempotency_key)` |
| `deliveries` | Unique `(tenant_id, event_id, endpoint_id)` |
| `delivery_attempts` | Unique `(delivery_id, attempt_number)` |

The event idempotency key is optional. PostgreSQL permits multiple NULL values under a normal unique constraint.

## 7. Indexing strategy

Indexes are designed around expected application queries.

| Table | Index |
|---|---|
| `api_keys` | Unique index on `key_hash` |
| `webhook_endpoints` | `(tenant_id, status)` |
| `endpoint_subscriptions` | `(tenant_id, event_type)` |
| `events` | `(tenant_id, created_at DESC)` |
| `deliveries` | `(tenant_id, status, created_at DESC)` |
| `deliveries` | `(status, next_attempt_at)` |
| `delivery_attempts` | `(delivery_id, attempt_number)` |
| `outbox_events` | `(status, created_at)` |

A partial index can be used for deliveries awaiting retry:

```sql
CREATE INDEX idx_deliveries_due_retry
ON deliveries (next_attempt_at)
WHERE status = 'RETRY_SCHEDULED';
```

Indexes should be validated against actual queries using PostgreSQL `EXPLAIN` and, when appropriate, `EXPLAIN ANALYZE`.

Foreign keys do not automatically create indexes on their referencing columns in PostgreSQL.

## 8. JSONB strategy

The `events.payload` column uses PostgreSQL JSONB.

Common metadata such as tenant ID, event type and creation timestamp remains in normal relational columns.

Variable business-specific event data is stored in JSONB.

Example:

```json
{
  "paymentId": "PAY-101",
  "amount": 2500,
  "currency": "INR"
}
```

JSONB supports structured querying and indexing. GIN or expression indexes should be introduced only when query requirements justify them.

## 9. Tenant isolation

Tenant identity is derived from the authenticated API key, not from an untrusted request-body field.

Application queries must include the authenticated tenant ID.

Example:

```sql
SELECT *
FROM webhook_endpoints
WHERE id = :endpointId
  AND tenant_id = :authenticatedTenantId;
```

Composite foreign keys enforce tenant ownership across related records.

PostgreSQL Row-Level Security may be considered as an additional safeguard later.

## 10. Delivery and outbox distinction

A delivery represents the business operation of sending one event to one endpoint.

An outbox event represents a message that must be published to Kafka.

These have independent lifecycles.

For example:

- Delivery status: `PENDING`, `PROCESSING`, `SUCCESS`, `RETRY_SCHEDULED`, `FAILED`.
- Outbox status: `PENDING`, `PUBLISHED`.

Initially, HookFlow publishes `delivery.ready` messages.

The initial outbox table uses an explicit `delivery_id` foreign key because its messages are delivery-related.

## 11. Atomic event ingestion

When a tenant publishes an event, one PostgreSQL transaction creates:

1. One event row.
2. One delivery row per matching endpoint.
3. One outbox row per newly created delivery.

All inserts commit together or roll back together.

The Outbox Publisher publishes committed messages to Kafka after the transaction completes.

## 12. Security and data handling

- Store API key hashes rather than raw API keys.
- Encrypt endpoint signing secrets at rest.
- Apply tenant-scoped authorization to all tenant-owned resources.
- Limit and sanitize stored HTTP response bodies.
- Avoid storing sensitive information unnecessarily.
- Treat endpoint URLs as untrusted input and apply SSRF protections before making outbound requests.

## 13. Future scalability considerations

Potential future improvements:

- PostgreSQL Row-Level Security.
- Table partitioning for high-volume events and attempts.
- JSONB GIN indexes where justified.
- Archival and retention policies.
- Read replicas for read-heavy workloads.
- Query optimization using production metrics.

These are not required for the initial version.