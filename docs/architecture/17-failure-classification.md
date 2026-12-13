# HookFlow — Module 5.1: Failure Classification

## 1. Purpose

Not all webhook delivery failures should be treated equally:
- Retrying an invalid destination URL or HTTP `400 Bad Request` wastes worker capacity and delays dead-letter visibility.
- Failing permanently on HTTP `429 Too Many Requests`, `503 Service Unavailable`, or a connection timeout drops recoverable deliveries.

Module 5.1 introduces a **configurable, structured failure classification layer** (`FailureClassifier`, `FailureClassification`, `FailureCategory`, `FailureClassificationProperties`).

---

## 2. Classification Matrix

| Outcome / Failure | `FailureCategory` | Retryable? | Default Treatment |
|---|---|---|---|
| HTTP `2xx` (`200`–`299`) | `SUCCESS` | No | Mark `DELIVERED` |
| HTTP `400`, `401`, `403`, `404`, `405`, `410`, `422` | `PERMANENT_HTTP` | No | Mark permanently `FAILED` immediately |
| HTTP `408`, `425`, `429`, `500`, `502`, `503`, `504` (and `5xx`) | `TRANSIENT_HTTP` | Yes | Schedule retry with backoff |
| `HttpTimeoutException`, `ConnectException`, `SocketTimeoutException`, `IOException` | `NETWORK_TRANSIENT` | Yes | Schedule retry with backoff |
| Invalid URI (`IllegalArgumentException`, `MalformedURLException`, `URISyntaxException`), `UnknownHostException`, `SSLException` | `INVALID_DESTINATION` | No *(configurable)* | Mark permanently `FAILED` immediately |

---

## 3. Configuration (`application.yml`)

```yaml
hookflow:
  delivery:
    classification:
      retryable-status-codes: 408,425,429,500,502,503,504
      permanent-status-codes: 400,401,403,404,405,410,422
      retry-all-5xx: true
      treat-redirects-as-permanent: true
      treat-unknown-host-as-permanent: true
      treat-ssl-errors-as-permanent: true
```

`permanent-status-codes` is evaluated before `retryable-status-codes`/`retry-all-5xx`, allowing operators to override individual status codes via configuration without code changes.
