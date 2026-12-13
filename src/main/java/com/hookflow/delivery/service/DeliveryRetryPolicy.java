package com.hookflow.delivery.service;

import com.hookflow.delivery.classification.FailureClassifier;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.time.Instant;

@Component
public class DeliveryRetryPolicy {

    private static final long BASE_DELAY_SECONDS = 5;
    private static final long MAX_DELAY_SECONDS = 3600;

    private final FailureClassifier failureClassifier;

    public DeliveryRetryPolicy() {
        this(new FailureClassifier());
    }

    @Autowired
    public DeliveryRetryPolicy(FailureClassifier failureClassifier) {
        this.failureClassifier = failureClassifier;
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
        int exponent = Math.min(attemptNumber - 1, 10);

        long delay = BASE_DELAY_SECONDS * (1L << exponent);

        delay = Math.min(delay, MAX_DELAY_SECONDS);

        return now.plusSeconds(delay);
    }
}
