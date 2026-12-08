package com.hookflow.delivery.service;

import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

class DeliveryRetryPolicyTest {

    private final DeliveryRetryPolicy policy = new DeliveryRetryPolicy();

    @Test
    void classifiesRetryableAndPermanentStatuses() {
        assertThat(policy.isRetryable(null)).isTrue();
        assertThat(policy.isRetryable(408)).isTrue();
        assertThat(policy.isRetryable(429)).isTrue();
        assertThat(policy.isRetryable(500)).isTrue();
        assertThat(policy.isRetryable(503)).isTrue();

        assertThat(policy.isRetryable(200)).isFalse();
        assertThat(policy.isRetryable(400)).isFalse();
        assertThat(policy.isRetryable(401)).isFalse();
        assertThat(policy.isRetryable(404)).isFalse();
    }

    @Test
    void calculatesExponentialBackoffCappedAtMaxDelay() {
        Instant now = Instant.parse("2026-12-08T00:00:00Z");

        assertThat(policy.calculateNextAttemptAt(1, now)).isEqualTo(now.plusSeconds(5));
        assertThat(policy.calculateNextAttemptAt(2, now)).isEqualTo(now.plusSeconds(10));
        assertThat(policy.calculateNextAttemptAt(3, now)).isEqualTo(now.plusSeconds(20));
        assertThat(policy.calculateNextAttemptAt(4, now)).isEqualTo(now.plusSeconds(40));
        assertThat(policy.calculateNextAttemptAt(12, now)).isEqualTo(now.plusSeconds(3600));
    }
}
