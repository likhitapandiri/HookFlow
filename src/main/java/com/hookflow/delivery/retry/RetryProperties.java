package com.hookflow.delivery.retry;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.time.Duration;

/**
 * Configurable settings for HookFlow's delivery retry engine:
 * attempt limits, exponential backoff, symmetric random jitter,
 * Retry-After handling, and scheduled retry polling.
 */
@ConfigurationProperties(prefix = "hookflow.delivery.retry")
public record RetryProperties(
        @DefaultValue("5") int maxAttempts,
        @DefaultValue("5s") Duration baseDelay,
        @DefaultValue("2.0") double multiplier,
        @DefaultValue("3600s") Duration maxDelay,
        @DefaultValue("0.2") double jitterFactor,
        @DefaultValue("true") boolean respectRetryAfter,
        @DefaultValue("3600s") Duration maxRetryAfter,
        @DefaultValue("1000ms") Duration schedulerFixedDelay,
        @DefaultValue("10") int schedulerBatchSize
) {

    public static RetryProperties defaults() {
        return new RetryProperties(
                5,
                Duration.ofSeconds(5),
                2.0,
                Duration.ofSeconds(3600),
                0.2,
                true,
                Duration.ofSeconds(3600),
                Duration.ofMillis(1000),
                10
        );
    }

    public static RetryProperties deterministicDefaults() {
        return new RetryProperties(
                5,
                Duration.ofSeconds(5),
                2.0,
                Duration.ofSeconds(3600),
                0.0,
                true,
                Duration.ofSeconds(3600),
                Duration.ofMillis(1000),
                10
        );
    }

    public RetryProperties {
        if (maxAttempts <= 0) {
            throw new IllegalArgumentException("maxAttempts must be greater than zero");
        }
        baseDelay = baseDelay == null ? Duration.ofSeconds(5) : baseDelay;
        if (baseDelay.isNegative()) {
            throw new IllegalArgumentException("baseDelay must not be negative");
        }
        if (multiplier < 1.0) {
            throw new IllegalArgumentException("multiplier must be >= 1.0");
        }
        maxDelay = maxDelay == null ? Duration.ofSeconds(3600) : maxDelay;
        if (maxDelay.compareTo(baseDelay) < 0) {
            throw new IllegalArgumentException("maxDelay must not be less than baseDelay");
        }
        if (jitterFactor < 0.0 || jitterFactor > 1.0) {
            throw new IllegalArgumentException("jitterFactor must be between 0.0 and 1.0");
        }
        maxRetryAfter = maxRetryAfter == null ? Duration.ofSeconds(3600) : maxRetryAfter;
        if (maxRetryAfter.isNegative()) {
            throw new IllegalArgumentException("maxRetryAfter must not be negative");
        }
        schedulerFixedDelay = schedulerFixedDelay == null ? Duration.ofMillis(1000) : schedulerFixedDelay;
        if (schedulerFixedDelay.isNegative() || schedulerFixedDelay.isZero()) {
            throw new IllegalArgumentException("schedulerFixedDelay must be positive");
        }
        if (schedulerBatchSize <= 0) {
            throw new IllegalArgumentException("schedulerBatchSize must be greater than zero");
        }
    }
}
