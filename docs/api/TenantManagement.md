## Tenant Management and API Key Authentication

## Overview

HookFlow is a multi-tenant platform. Each customer is represented by a tenant.

Tenant management provides the foundation for isolating customer data and authenticating API requests.

This module introduces:

- Tenant registration.
- Tenant retrieval.
- Tenant activation and deactivation.
- API key generation.
- API key hashing and verification.
- Tenant-aware request authentication.

## Database Design

### `tenants`

Stores tenant information.

Important fields:

- `id`: UUID primary key.
- `name`: Tenant name.
- `status`: Active or inactive.
- `created_at`: Creation timestamp.

### `api_keys`

Stores API key metadata and verification hashes.

Important fields:

- `id`: UUID primary key.
- `tenant_id`: Foreign key referencing `tenants`.
- `key_id`: Public identifier used to locate the API key.
- `key_hash`: SHA-256 hash of the secret portion.
- `name`: Human-readable API key name.
- `created_at`: Creation timestamp.
- `revoked_at`: Revocation timestamp, nullable.

The API key table has a foreign key to the tenant table and indexes to support key lookup and tenant-scoped queries.

## API Key Format

The generated API key follows this format:

```text
hf_live_<key-id>.<secret>
```

The key has two parts:

- `key-id`: Identifies the stored API key record.
- `secret`: A randomly generated secret used to authenticate the request.

The complete API key is returned only when it is generated. The raw secret is not stored in the database.

## API Key Security

API keys are generated using a cryptographically secure random generator.

The secret portion is hashed using SHA-256 before storage.

During authentication:

1. Read the `X-API-Key` request header.
2. Parse the key identifier and secret.
3. Find the stored API key using its identifier.
4. Hash the supplied secret.
5. Compare the calculated hash with the stored hash using a constant-time comparison.
6. Check whether the key has been revoked.
7. Check whether the associated tenant is active.
8. Establish the authenticated tenant principal.

The raw API key should never be logged or returned in normal API responses.

## Authentication Flow

```text
Incoming HTTP Request
        |
        v
Read X-API-Key Header
        |
        v
Parse Key ID and Secret
        |
        v
Find API Key Record
        |
        v
Hash Supplied Secret
        |
        v
Compare Stored Hash
        |
        v
Check Revocation and Tenant Status
        |
        v
Create TenantPrincipal
        |
        v
Continue Request
```

Invalid or missing credentials should result in an authentication failure.

Unexpected infrastructure failures, such as database outages, should not be silently converted into invalid-credential responses.

## Tenant Principal

After successful authentication, the application stores tenant identity in the Spring Security authentication context.

The `TenantPrincipal` contains tenant information such as:

- Tenant ID.
- Tenant name.

Controllers and services use the authenticated principal to determine which tenant owns the current request.

## Tenant Isolation

Tenant isolation is a core security requirement.

For tenant-owned resources, queries must include the authenticated tenant ID.

Example repository method:

```java
Optional<WebhookEndpoint> findByIdAndTenant_Id(
    UUID endpointId,
    UUID tenantId
);
```

Do not trust a tenant ID supplied by the client to decide which tenant's data can be accessed.

Every tenant-scoped read, update, and delete operation must enforce ownership.

## API Operations

The tenant API includes:

| Method | Endpoint | Purpose |
|---|---|---|
| POST | `/api/v1/tenants/register` | Register a tenant and generate its initial API key |
| GET | `/api/v1/tenants/me` | Retrieve the authenticated tenant |
| POST | `/api/v1/tenants/me/deactivate` | Deactivate the authenticated tenant |

Tenant registration is public because the caller does not yet have an API key.

The authenticated tenant can deactivate itself. Reactivation should be reserved for a separate administrative authorization flow.

## Transaction Management

Tenant registration creates the tenant and its initial API key in one transaction.

If API key creation fails, tenant creation should roll back as well.

This prevents partially registered tenants.

## Verification Checklist

- Register a new tenant.
- Confirm that a new API key is returned.
- Confirm that the raw API key is not stored in the database.
- Call the authenticated tenant endpoint with a valid key.
- Call an authenticated endpoint with an invalid key.
- Revoke or deactivate a tenant and verify access is rejected.
- Verify that tenant-owned resource queries use the authenticated tenant ID.

## Result

HookFlow has a tenant identity and API key authentication foundation. Requests can be associated with a tenant, enabling tenant-scoped authorization and data access.

## Security Considerations

- Never commit API keys or database credentials.
- Never log raw API keys.
- Use HTTPS in deployed environments.
- Keep authentication failures separate from unexpected infrastructure failures.
- Apply tenant ownership checks in every tenant-scoped service operation.
- Introduce key rotation and administrative key management as the platform evolves.

## Future Work

- API key rotation and multiple-key management.
- Administrative tenant activation.
- Rate limiting per tenant.
- Audit logging for security-sensitive operations.
