package com.hookflow.delivery.retry;

import java.time.Duration;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.Optional;

/**
 * Parses HTTP {@code Retry-After} response headers per RFC 9110 §10.2.3,
 * supporting both non-negative delay-seconds and HTTP-date values.
 */
public final class RetryAfterParser {

    private RetryAfterParser() {}

    public static Optional<Duration> parseDelay(String headerValue, Instant now) {
        if (headerValue == null || headerValue.isBlank() || now == null) {
            return Optional.empty();
        }

        String trimmed = headerValue.trim();

        try {
            long seconds = Long.parseLong(trimmed);
            if (seconds < 0) {
                return Optional.empty();
            }
            return Optional.of(Duration.ofSeconds(seconds));
        } catch (NumberFormatException ignored) {
            // Fall through to HTTP-date parsing
        }

        try {
            Instant retryAt = ZonedDateTime
                    .parse(trimmed, DateTimeFormatter.RFC_1123_DATE_TIME)
                    .toInstant();
            Duration delay = Duration.between(now, retryAt);
            return Optional.of(delay.isNegative() ? Duration.ZERO : delay);
        } catch (DateTimeParseException ignored) {
            return Optional.empty();
        }
    }
}
