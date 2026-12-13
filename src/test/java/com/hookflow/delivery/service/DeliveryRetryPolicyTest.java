package com.hookflow.delivery.service;

import com.hookflow.delivery.classification.FailureClassifier;
import com.hookflow.delivery.retry.RetryProperties;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import java.time.Duration;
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

    @Test
    void appliesSymmetricRandomJitterWithinConfiguredBounds() {
        Instant now = Instant.parse("2026-12-08T00:00:00Z");
        RetryProperties props = new RetryProperties(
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

        DeliveryRetryPolicy lowJitter = new DeliveryRetryPolicy(new FailureClassifier(), props, () -> 0.0);
        DeliveryRetryPolicy midJitter = new DeliveryRetryPolicy(new FailureClassifier(), props, () -> 0.5);
        DeliveryRetryPolicy highJitter = new DeliveryRetryPolicy(new FailureClassifier(), props, () -> 1.0);

        assertThat(lowJitter.calculateNextAttemptAt(1, now)).isEqualTo(now.plusSeconds(4));
        assertThat(midJitter.calculateNextAttemptAt(1, now)).isEqualTo(now.plusSeconds(5));
        assertThat(highJitter.calculateNextAttemptAt(1, now)).isEqualTo(now.plusSeconds(6));
        assertThat(highJitter.calculateNextAttemptAt(12, now)).isEqualTo(now.plusSeconds(3600));
    }

    @Test
    void respectsRetryAfterHeaderAndCapsAtMaxRetryAfter() {
        Instant now = Instant.parse("2026-12-13T12:00:00Z");
        DeliveryRetryPolicy jitterFreePolicy = new DeliveryRetryPolicy(
                new FailureClassifier(),
                RetryProperties.deterministicDefaults(),
                () -> 0.5
        );

        assertThat(jitterFreePolicy.calculateNextAttemptAt(1, now, "45"))
                .isEqualTo(now.plusSeconds(45));

        assertThat(jitterFreePolicy.calculateNextAttemptAt(1, now, "Sun, 13 Dec 2026 12:01:30 GMT"))
                .isEqualTo(now.plusSeconds(90));

        // Shorter Retry-After does not undercut larger exponential backoff (attempt 3 = 20s)
        assertThat(jitterFreePolicy.calculateNextAttemptAt(3, now, "2"))
                .isEqualTo(now.plusSeconds(20));

        // Excessive Retry-After is capped at maxRetryAfter (3600s)
        assertThat(jitterFreePolicy.calculateNextAttemptAt(1, now, "99999"))
                .isEqualTo(now.plusSeconds(3600));
    }

    @Test
    void bindsRetryPropertiesFromConfiguration() {
        new ApplicationContextRunner()
                .withUserConfiguration(PropsConfig.class)
                .withPropertyValues(
                        "hookflow.delivery.retry.max-attempts=7",
                        "hookflow.delivery.retry.base-delay=3s",
                        "hookflow.delivery.retry.multiplier=3.0",
                        "hookflow.delivery.retry.max-delay=600s",
                        "hookflow.delivery.retry.jitter-factor=0.15",
                        "hookflow.delivery.retry.respect-retry-after=false",
                        "hookflow.delivery.retry.max-retry-after=120s",
                        "hookflow.delivery.retry.scheduler-fixed-delay=2000ms",
                        "hookflow.delivery.retry.scheduler-batch-size=25"
                )
                .run(context -> {
                    RetryProperties props = context.getBean(RetryProperties.class);
                    assertThat(props.maxAttempts()).isEqualTo(7);
                    assertThat(props.baseDelay()).isEqualTo(Duration.ofSeconds(3));
                    assertThat(props.multiplier()).isEqualTo(3.0);
                    assertThat(props.maxDelay()).isEqualTo(Duration.ofSeconds(600));
                    assertThat(props.jitterFactor()).isEqualTo(0.15);
                    assertThat(props.respectRetryAfter()).isFalse();
                    assertThat(props.maxRetryAfter()).isEqualTo(Duration.ofSeconds(120));
                    assertThat(props.schedulerFixedDelay()).isEqualTo(Duration.ofMillis(2000));
                    assertThat(props.schedulerBatchSize()).isEqualTo(25);
                });
    }

    @EnableConfigurationProperties(RetryProperties.class)
    static class PropsConfig {}
}
