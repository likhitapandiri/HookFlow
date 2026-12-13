package com.hookflow.delivery.retry;

import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

class RetryAfterParserTest {

    @Test
    void parsesNonNegativeIntegerDelaySeconds() {
        Instant now = Instant.parse("2026-12-13T12:00:00Z");

        assertThat(RetryAfterParser.parseDelay("30", now)).contains(Duration.ofSeconds(30));
        assertThat(RetryAfterParser.parseDelay(" 0 ", now)).contains(Duration.ZERO);
    }

    @Test
    void parsesRfc1123HttpDateAndClampsPastDatesToZero() {
        Instant now = Instant.parse("2026-12-13T12:00:00Z");

        assertThat(RetryAfterParser.parseDelay("Sun, 13 Dec 2026 12:02:15 GMT", now))
                .contains(Duration.ofSeconds(135));
        assertThat(RetryAfterParser.parseDelay("Sun, 13 Dec 2026 11:59:00 GMT", now))
                .contains(Duration.ZERO);
    }

    @Test
    void ignoresBlankNegativeAndMalformedValues() {
        Instant now = Instant.parse("2026-12-13T12:00:00Z");

        assertThat(RetryAfterParser.parseDelay(null, now)).isEmpty();
        assertThat(RetryAfterParser.parseDelay("  ", now)).isEmpty();
        assertThat(RetryAfterParser.parseDelay("-10", now)).isEmpty();
        assertThat(RetryAfterParser.parseDelay("tomorrow", now)).isEmpty();
    }
}
