# Event Publishing API

## Endpoint

`POST /api/v1/events`

## Authentication

Requires a valid tenant API key through the `X-API-Key` header.

Tenant identity is derived from the authenticated principal. Clients cannot supply or override tenant identity in the request body.

## Headers

- `X-API-Key` (required): Valid tenant API key.
- `Idempotency-Key` (optional, max 128 chars, `[a-zA-Z0-9._:-]+`): Prevents duplicate event creation on client retries. Scoped per tenant.

## Request

```json
{
  "eventType": "payment.success",
  "payload": {
    "paymentId": "PAY-1001",
    "amount": 1500,
    "currency": "INR"
  }
}
```

## Validation

- `eventType` is required.
- Maximum event type length: 120 characters.
- Event type supports dot-separated alphanumeric segments, underscores and hyphens.
- `payload` is required.
- Payload root must be a JSON object.
- Maximum request body size: 1 MB.

## Successful Response

HTTP `202 Accepted`

```json
{
  "eventId": "a17d5e60-9c4b-4b5c-8a12-7f4a1c9d1234",
  "eventType": "payment.success",
  "status": "ACCEPTED",
  "createdAt": "2026-12-07T12:30:00Z",
  "duplicate": false
}
```

When an identical request is retried with the same `Idempotency-Key`, HookFlow returns `202 Accepted` with the original `eventId`, `"duplicate": true`, and header `X-Idempotent-Replay: true` without creating a second event.

A successful response is returned only after durable event persistence.

## Error Responses

| HTTP Status | Description |
|---|---|
| 400 | Invalid request or malformed `Idempotency-Key` |
| 401 | Missing or invalid API key |
| 403 | Access forbidden |
| 409 | `Idempotency-Key` reused with a different `eventType` or `payload` |
| 413 | Request body too large |
| 415 | Unsupported media type |
| 500 | Unexpected server error |

## Processing

1. Authenticate the tenant.
2. Validate the request.
3. Persist the event.
4. Return the generated event ID and acceptance status.

Subscription matching and webhook delivery are handled by subsequent processing modules.