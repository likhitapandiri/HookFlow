# HookFlow — Module 4.1: API Idempotency

## 1. Purpose

When a tenant publishes an event via `POST /api/v1/events`, network timeouts or client retries can cause the exact same request to arrive more than once. Without API idempotency, HookFlow would create two independent `events`, two sets of `deliveries`, and duplicate webhook notifications.

Module 4.1 adds **tenant-scoped API idempotency** using the optional `Idempotency-Key` HTTP header.

---

## 2. Database Schema (`V9__add_event_idempotency_key.sql`)

Added to `events`:

| Column | Type | Purpose |
|---|---|---|
| `idempotency_key` | `VARCHAR(128)` (nullable) | Client-supplied idempotency key |
| `request_hash` | `VARCHAR(64)` (nullable) | Canonical SHA-256 hash of `eventType` + sorted JSON `payload` |

Tenant-scoped unique constraint:

```sql
ALTER TABLE events
    ADD CONSTRAINT uq_events_tenant_idempotency_key
        UNIQUE (tenant_id, idempotency_key);
```

- **Tenant isolation**: Tenant A and Tenant B can independently use `Idempotency-Key: pay-101` without colliding.
- **Optional keys**: PostgreSQL permits multiple `NULL` values under a standard `UNIQUE` constraint, so callers not passing `Idempotency-Key` continue working normally.

---

## 3. Request Handling & Concurrency Flow

```text
POST /api/v1/events (Header: Idempotency-Key: pay-101)
   |
   v
1. EventIdempotencyService.normalizeKey()
   - Validates length (<= 128), non-blank, allowed chars [a-zA-Z0-9._:-]
   |
   v
2. EventIdempotencyService.computeRequestHash()
   - Canonicalizes JSON object keys lexicographically -> SHA-256
   |
   v
3. Fast-path lookup: findByTenantIdAndIdempotencyKey(tenantId, key)
   |-- Found & hash matches    -> 202 Accepted (X-Idempotent-Replay: true, duplicate: true, original eventId)
   |-- Found & hash mismatches -> 409 Conflict (IdempotencyConflictException)
   |
   v (Not found)
4. EventPersistenceService.persistEventAndDeliveries (@Transactional)
   - saveAndFlush(Event) + DeliveryCreationService -> OutboxEvent
   |
   |-- Success -> 202 Accepted (duplicate: false)
   |
   |-- Concurrent race hits uq_events_tenant_idempotency_key (DataIntegrityViolationException):
         - Inner TX rolls back cleanly
         - Re-query findByTenantIdAndIdempotencyKey in fresh read TX
         - Verify requestHash -> return winner's eventId (duplicate: true) or 409 Conflict
```

### Why `EventPublishingServiceImpl` Coordinates Outside `EventPersistenceService`
When `saveAndFlush` violates `uq_events_tenant_idempotency_key` under PostgreSQL/Hibernate, that transaction is marked rollback-only. Keeping the `@Transactional` write boundary inside `EventPersistenceService` lets `EventPublishingServiceImpl` catch `DataIntegrityViolationException` cleanly and query the winning `Event` in a fresh read transaction.
