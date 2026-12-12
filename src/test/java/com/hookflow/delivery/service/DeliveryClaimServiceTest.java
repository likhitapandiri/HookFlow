package com.hookflow.delivery.service;

import com.hookflow.common.time.TimeService;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThat;

class DeliveryClaimServiceTest {

    @Test
    void leaseExpirationRespectsMinimumAndEndpointTimeoutPlusBuffer() {
        Instant now = Instant.parse("2026-12-12T10:00:00Z");
        TimeService timeService = new TimeService(Clock.fixed(now, ZoneOffset.UTC));

        DeliveryClaimService service = new DeliveryClaimService(
                timeService,
                Duration.ofSeconds(30),
                Duration.ofSeconds(15)
        );

        // Short endpoint timeout (5s) + 15s buffer = 20s -> uses 30s minimum lease
        assertThat(service.calculateLeaseExpiresAt(now, 5000))
                .isEqualTo(now.plusSeconds(30));

        // Slow endpoint timeout (30s) + 15s buffer = 45s -> extends beyond 30s minimum
        assertThat(service.calculateLeaseExpiresAt(now, 30000))
                .isEqualTo(now.plusSeconds(45));
    }
}
