# HookFlow — Module 5.2: Retry Engine

## 1. Purpose

Webhook receivers frequently suffer transient outages, restarts, or temporary rate limiting. HookFlow must retry recoverable failures **without blocking worker or Kafka consumer threads** (no `Thread.sleep(...)` inside workers), while respecting server backpressure (`Retry-After`) and avoiding thundering-herd retry spikes.

---

## 2. Core Capabilities

1. **Configurable Maximum Attempts (`max-attempts`)**
   - `RetryProperties` configures `hookflow.delivery.retry.max-attempts` (default `5`).
   - `DeliveryCreationService` persists that limit onto `deliveries.max_attempts` when creating each `Delivery`.
   - `DeliveryAttemptService.markFailed(...)` checks `delivery.getAttemptCount() < delivery.getMaxAttempts()`. Once exhausted, the delivery transitions to terminal `FAILED` with `next_attempt_at = NULL`.

2. **Exponential Backoff + Bounded Symmetric Random Jitter**
   - Raw delay for attempt $n$: $\min(\text{maxDelay}, \text{baseDelay} \times \text{multiplier}^{n - 1})$.
   - With default settings (`base-delay: 5s`, `multiplier: 2.0`):
     - Attempt 1 failure -> ~5s
     - Attempt 2 failure -> ~10s
     - Attempt 3 failure -> ~20s
     - Attempt 4 failure -> ~40s
   - Symmetric jitter (`jitter-factor: 0.2`) spreads retries within $\pm 20\%$ of the backoff window (clamped at `max-delay`), preventing synchronized retry storms across many failing deliveries.

3. **HTTP `Retry-After` Backpressure (`RetryAfterParser`)**
   - `WebhookHttpClient` captures the `Retry-After` response header into `WebhookHttpResult.retryAfterHeader()`.
   - `RetryAfterParser` supports both RFC 9110 §10.2.3 formats:
     - Non-negative delay-seconds (e.g., `Retry-After: 45`)
     - RFC-1123 HTTP-date (e.g., `Retry-After: Sun, 13 Dec 2026 12:01:30 GMT`)
   - When `respect-retry-after=true`, the delay becomes `max(jitteredBackoff, min(retryAfterDelay, maxRetryAfter))`, ensuring HookFlow neither hammers a server asking for a longer pause nor undercuts its own exponential backoff when a server returns a tiny/stale header.

4. **Non-Blocking Persistent `next_attempt_at` & `DeliveryRetryScheduler`**
   - When an attempt fails and is retryable, `DeliveryAttemptService` computes `next_attempt_at`, stores it in PostgreSQL (`deliveries.next_attempt_at`), clears worker lease fields, sets `status = 'PENDING'`, and commits immediately — freeing the worker thread immediately.
   - `DeliveryRetryScheduler` (active when `hookflow.kafka.enabled=true`) periodically polls PostgreSQL via `DeliveryClaimService.claimDueRetries(batchSize)`:
     `WHERE status = 'PENDING' AND next_attempt_at IS NOT NULL AND next_attempt_at <= :now FOR UPDATE SKIP LOCKED`
     and dispatches due retries directly to `DeliveryWorker.processDelivery(...)`.
   - When `hookflow.kafka.enabled=false`, `DeliveryWorker.processPendingDeliveries()` handles both new deliveries (`next_attempt_at IS NULL`) and due retries (`next_attempt_at <= :now`) in one poll query.

---

## 3. Configuration (`application.yml`)

```yaml
hookflow:
  delivery:
    retry:
      max-attempts: 5
      base-delay: 5s
      multiplier: 2.0
      max-delay: 3600s
      jitter-factor: 0.2
      respect-retry-after: true
      max-retry-after: 3600s
      scheduler-fixed-delay: 1000ms
      scheduler-batch-size: 10
```
