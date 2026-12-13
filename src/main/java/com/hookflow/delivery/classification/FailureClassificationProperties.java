package com.hookflow.delivery.classification;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.Set;

/**
 * Configurable rules controlling how HookFlow classifies HTTP responses
 * and network/destination exceptions as retryable vs. permanent failures.
 */
@ConfigurationProperties(prefix = "hookflow.delivery.classification")
public record FailureClassificationProperties(
        Set<Integer> retryableStatusCodes,
        Set<Integer> permanentStatusCodes,
        boolean retryAll5xx,
        boolean treatRedirectsAsPermanent,
        boolean treatUnknownHostAsPermanent,
        boolean treatSslErrorsAsPermanent
) {

    private static final Set<Integer> DEFAULT_RETRYABLE_STATUS_CODES = Set.of(408, 425, 429, 500, 502, 503, 504);
    private static final Set<Integer> DEFAULT_PERMANENT_STATUS_CODES = Set.of(400, 401, 403, 404, 405, 410, 422);

    public static FailureClassificationProperties defaults() {
        return new FailureClassificationProperties(
                DEFAULT_RETRYABLE_STATUS_CODES,
                DEFAULT_PERMANENT_STATUS_CODES,
                true,
                true,
                true,
                true
        );
    }

    public FailureClassificationProperties {
        retryableStatusCodes = retryableStatusCodes == null
                ? DEFAULT_RETRYABLE_STATUS_CODES
                : Set.copyOf(retryableStatusCodes);
        permanentStatusCodes = permanentStatusCodes == null
                ? DEFAULT_PERMANENT_STATUS_CODES
                : Set.copyOf(permanentStatusCodes);
    }
}
