package com.hookflow.delivery.service;

import com.hookflow.delivery.classification.FailureClassifier;
import com.hookflow.delivery.retry.RetryAfterParser;
import com.hookflow.delivery.retry.RetryProperties;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.DoubleSupplier;

/**
 * Computes delivery retry eligibility and next attempt timestamps using configurable
 * exponential backoff, symmetric random jitter, and HTTP {@code Retry-After} backpressure.
 */
@Component
@EnableConfigurationProperties(RetryProperties.class)
public class DeliveryRetryPolicy {

    private final FailureClassifier failureClassifier;
    private final RetryProperties retryProperties;
    private final DoubleSupplier randomFractionSupplier;

    public DeliveryRetryPolicy() {
        this(
                new FailureClassifier(),
                RetryProperties.deterministicDefaults(),
                () -> ThreadLocalRandom.current().nextDouble()
        );
    }

    public DeliveryRetryPolicy(FailureClassifier failureClassifier) {
        this(
                failureClassifier,
                RetryProperties.deterministicDefaults(),
                () -> ThreadLocalRandom.current().nextDouble()
        );
    }

    @Autowired
    public DeliveryRetryPolicy(
            FailureClassifier failureClassifier,
            RetryProperties retryProperties
    ) {
        this(
                failureClassifier,
                retryProperties,
                () -> ThreadLocalRandom.current().nextDouble()
        );
    }

    public DeliveryRetryPolicy(
            FailureClassifier failureClassifier,
            RetryProperties retryProperties,
            DoubleSupplier randomFractionSupplier
    ) {
        this.failureClassifier = failureClassifier == null ? new FailureClassifier() : failureClassifier;
        this.retryProperties = retryProperties == null ? RetryProperties.deterministicDefaults() : retryProperties;
        this.randomFractionSupplier = randomFractionSupplier == null
                ? () -> ThreadLocalRandom.current().nextDouble()
                : randomFractionSupplier;
    }

    public int getMaxAttempts() {
        return retryProperties.maxAttempts();
    }

    public boolean isRetryable(Integer responseStatus) {
        if (responseStatus == null) {
            return true;
        }
        return failureClassifier.classifyHttpStatus(responseStatus).retryable();
    }

    public Instant calculateNextAttemptAt(
            int attemptNumber,
            Instant now
    ) {
        return calculateNextAttemptAt(attemptNumber, now, null);
    }

    public Instant calculateNextAttemptAt(
            int attemptNumber,
            Instant now,
            String retryAfterHeader
    ) {
        long baseDelayMs = retryProperties.baseDelay().toMillis();
        long maxDelayMs = retryProperties.maxDelay().toMillis();
        int exponent = Math.max(0, Math.min(attemptNumber - 1, 30));

        double rawDelayMs = baseDelayMs * Math.pow(retryProperties.multiplier(), exponent);
        long cappedBackoffMs = rawDelayMs >= maxDelayMs ? maxDelayMs : Math.round(rawDelayMs);

        long jitteredBackoffMs = applyJitter(cappedBackoffMs, maxDelayMs);
        long effectiveDelayMs = applyRetryAfter(jitteredBackoffMs, now, retryAfterHeader);

        return now.plusMillis(effectiveDelayMs);
    }

    private long applyJitter(long backoffMs, long maxDelayMs) {
        double jitterFactor = retryProperties.jitterFactor();
        if (jitterFactor <= 0.0 || backoffMs <= 0) {
            return backoffMs;
        }

        double fraction = Math.max(0.0, Math.min(1.0, randomFractionSupplier.getAsDouble()));
        double jitterScale = 1.0 + ((fraction * 2.0) - 1.0) * jitterFactor;
        long jitteredMs = Math.round(backoffMs * jitterScale);
        long minFloorMs = Math.min(1000L, backoffMs);

        return Math.max(minFloorMs, Math.min(maxDelayMs, jitteredMs));
    }

    private long applyRetryAfter(long backoffDelayMs, Instant now, String retryAfterHeader) {
        if (!retryProperties.respectRetryAfter()
                || retryAfterHeader == null
                || retryAfterHeader.isBlank()) {
            return backoffDelayMs;
        }

        long maxRetryAfterMs = retryProperties.maxRetryAfter().toMillis();
        return RetryAfterParser.parseDelay(retryAfterHeader, now)
                .map(requestedDelay -> {
                    long clampedMs = Math.min(requestedDelay.toMillis(), maxRetryAfterMs);
                    return Math.max(backoffDelayMs, clampedMs);
                })
                .orElse(backoffDelayMs);
    }
}
