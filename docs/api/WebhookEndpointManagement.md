# Webhook Endpoint Management

## Overview

This module allows tenants to register and manage the HTTP endpoints to which HookFlow will eventually deliver webhook events.

Each endpoint belongs to a tenant and can subscribe to one or more event types.

The module provides:

- Endpoint registration.
- Endpoint listing.
- Endpoint configuration updates.
- Endpoint activation and deactivation.
- Event subscription management.
- Endpoint timeout configuration.
- Signing secret generation and rotation.

This module manages endpoint configuration. Actual asynchronous event delivery, retries, and delivery-attempt tracking are implemented in later modules.

## Database Design

### `webhook_endpoints`

Stores webhook destination configuration.

Important fields:

- `id`: UUID primary key.
- `tenant_id`: Foreign key referencing the owning tenant.
- `url`: Destination URL.
- `description`: Optional endpoint description.
- `status`: Active or inactive.
- `timeout_ms`: Configured request timeout.
- `signing_secret_encrypted`: Encrypted signing secret.
- `created_at`: Creation timestamp.
- `updated_at`: Last update timestamp.

Indexes support tenant-scoped endpoint listing and status filtering.

Constraints validate allowed endpoint status values and timeout ranges.

### `endpoint_subscriptions`

Stores the event types subscribed to by each endpoint.

Important fields:

- `id`: UUID primary key.
- `endpoint_id`: Foreign key referencing `webhook_endpoints`.
- `event_type`: Subscribed event type.
- `created_at`: Creation timestamp.

A unique constraint on `(endpoint_id, event_type)` prevents duplicate subscriptions for the same endpoint.

## Relationship Model

```text
Tenant
  |
  | 1-to-many
  v
Webhook Endpoint
  |
  | 1-to-many
  v
Endpoint Subscription
```

One tenant can register multiple endpoints.

One endpoint can subscribe to multiple event types.

## Endpoint Lifecycle

Endpoints support active and inactive states.

- Active: Eligible for future event delivery.
- Inactive: Not eligible for future event delivery.

Deactivation is implemented as a status change rather than physical deletion.

This preserves endpoint configuration and subscription history for future operational and audit use cases.

## Event Subscriptions

An endpoint can subscribe to event types such as:

```text
payment.created
payment.failed
user.registered
order.completed
```

Event types are normalized before persistence:

- Trim surrounding whitespace.
- Convert to lowercase.
- Validate the permitted event-name format.
- Prevent duplicate subscriptions.

The endpoint subscription table has a unique constraint to enforce uniqueness at the database level as well.

## Endpoint Timeout

Each endpoint has a configurable timeout in milliseconds.

The timeout represents the intended maximum duration for a future delivery request.

Storing the timeout does not itself enforce a network timeout. The HTTP delivery client must apply this value when actual webhook delivery is implemented.

## Signing Secrets

Webhook signing secrets allow HookFlow to authenticate webhook payloads for receiving applications.

A signing secret is generated using a cryptographically secure random generator.

The secret is returned to the tenant when the endpoint is created or when its secret is rotated.

The application must be able to retrieve the secret later to calculate an HMAC signature. Therefore, unlike API key secrets, webhook signing secrets cannot be stored only as one-way hashes.

### Encryption at Rest

The signing secret is encrypted using authenticated encryption such as AES-256-GCM.

The encryption key is supplied through the environment:

```yaml
hookflow:
  encryption:
    key: ${HOOKFLOW_ENCRYPTION_KEY}
```

Generate a 32-byte key for local development:

```bash
openssl rand -base64 32
```

Keep the key outside source control.

Use a managed secrets service or KMS-backed key management in production.

Changing the encryption key without migrating existing encrypted values will make those values unreadable. Key rotation must account for existing ciphertext, for example through controlled re-encryption or versioned encryption keys.

### Secret Exposure

- Never include the encrypted or plaintext signing secret in ordinary endpoint list responses.
- Return the plaintext secret only at creation or rotation.
- Do not log signing secrets.
- Do not commit encryption keys.

## Tenant Isolation

Every endpoint operation must verify that the endpoint belongs to the authenticated tenant.

Use the tenant ID from `TenantPrincipal`, not a tenant ID supplied by the request.

Example:

```java
findByIdAndTenant_Id(endpointId, tenantId)
```

If an endpoint does not exist or belongs to another tenant, return a not-found response rather than revealing another tenant's resource.

## API Operations

| Method | Endpoint | Purpose |
|---|---|---|
| POST | `/api/v1/endpoints` | Create an endpoint |
| GET | `/api/v1/endpoints` | List the authenticated tenant's endpoints |
| PUT | `/api/v1/endpoints/{endpointId}` | Update endpoint configuration |
| POST | `/api/v1/endpoints/{endpointId}/deactivate` | Deactivate an endpoint |
| POST | `/api/v1/endpoints/{endpointId}/subscriptions` | Add an event subscription |
| DELETE | `/api/v1/endpoints/{endpointId}/subscriptions/{eventType}` | Remove an event subscription |

If signing secret rotation is implemented, expose it through a dedicated authenticated endpoint and return the new plaintext secret only once.

## Request Validation

Endpoint creation and updates should validate:

- URL format.
- Allowed URL scheme.
- Description length.
- Timeout range.
- Event type format.
- Required fields.

A URL format check alone is not sufficient to make a destination safe.

## SSRF Security Considerations

Webhook delivery creates a server-side request forgery (SSRF) risk because tenants control destination URLs.

Before implementing outbound delivery, the HTTP client must protect against:

- Loopback addresses.
- Private network addresses.
- Link-local and reserved addresses.
- DNS rebinding.
- Redirects to blocked destinations.
- Hostname resolution changing between validation and connection.

Destination validation must be enforced at the network connection boundary, not only when an endpoint is registered.

HTTPS alone does not prevent SSRF.

## Important Query Consideration

When listing endpoints and their subscriptions, avoid issuing one subscription query per endpoint.

That pattern can cause an N+1 query problem as the number of endpoints increases.

A batch query or suitable fetch strategy should be used when optimizing endpoint listing.

## Verification Checklist

- Create an endpoint using an authenticated tenant.
- Confirm the endpoint is stored with the correct tenant ID.
- Confirm the signing secret is returned only at creation or rotation.
- Confirm the stored signing secret is encrypted.
- List endpoints and verify tenant scoping.
- Update endpoint configuration.
- Add a subscription.
- Attempt to add a duplicate subscription.
- Remove a subscription.
- Deactivate an endpoint.
- Attempt to access another tenant's endpoint and verify it is not exposed.

## Result

HookFlow has the endpoint configuration layer required for future webhook event routing and delivery.

Tenants can manage their destinations, event subscriptions, timeout configuration, and signing secrets while endpoint ownership is enforced through tenant authentication.

## Future Work

- Implement event ingestion and event contracts.
- Match incoming events against endpoint subscriptions.
- Implement asynchronous delivery workers.
- Apply endpoint-specific HTTP timeouts.
- Calculate HMAC signatures for outgoing requests.
- Implement retries, exponential backoff, and delivery-attempt tracking.
- Add SSRF-safe outbound HTTP handling.
- Add endpoint health and delivery observability.
