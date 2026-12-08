
package com.hookflow.delivery.service;

import org.springframework.stereotype.Component;

import java.time.Instant;

@Component
public class DeliveryRetryPolicy {

    private static final long BASE_DELAY_SECONDS = 5;
    private static final long MAX_DELAY_SECONDS = 3600;

    public boolean isRetryable(Integer responseStatus) {

        // No HTTP response: usually a connection or timeout failure.
        if (responseStatus == null) {
            return true;
        }

        return responseStatus == 408
                || responseStatus == 429
                || responseStatus >= 500;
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
