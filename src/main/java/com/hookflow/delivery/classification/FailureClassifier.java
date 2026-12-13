package com.hookflow.delivery.classification;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.stereotype.Component;

import javax.net.ssl.SSLException;
import java.io.IOException;
import java.net.ConnectException;
import java.net.MalformedURLException;
import java.net.SocketTimeoutException;
import java.net.URISyntaxException;
import java.net.UnknownHostException;
import java.net.http.HttpConnectTimeoutException;
import java.net.http.HttpTimeoutException;
import java.nio.channels.UnresolvedAddressException;

/**
 * Classifies webhook HTTP status codes and transport/destination exceptions into
 * actionable retryable vs. permanent outcomes according to {@link FailureClassificationProperties}.
 */
@Component
@EnableConfigurationProperties(FailureClassificationProperties.class)
public class FailureClassifier {

    private final FailureClassificationProperties properties;

    public FailureClassifier() {
        this(FailureClassificationProperties.defaults());
    }

    @Autowired
    public FailureClassifier(FailureClassificationProperties properties) {
        this.properties = properties == null ? FailureClassificationProperties.defaults() : properties;
    }

    public FailureClassification classifyHttpStatus(int statusCode) {
        if (statusCode >= 200 && statusCode < 300) {
            return new FailureClassification(
                    FailureCategory.SUCCESS,
                    false,
                    "Endpoint returned HTTP " + statusCode
            );
        }

        if (properties.permanentStatusCodes().contains(statusCode)) {
            return new FailureClassification(
                    FailureCategory.PERMANENT_HTTP,
                    false,
                    "Permanent HTTP " + statusCode
            );
        }

        if (properties.retryableStatusCodes().contains(statusCode)
                || (properties.retryAll5xx() && statusCode >= 500 && statusCode <= 599)) {
            return new FailureClassification(
                    FailureCategory.TRANSIENT_HTTP,
                    true,
                    "Transient HTTP " + statusCode
            );
        }

        if (statusCode >= 300 && statusCode < 400) {
            boolean retryable = !properties.treatRedirectsAsPermanent();
            return new FailureClassification(
                    retryable ? FailureCategory.TRANSIENT_HTTP : FailureCategory.PERMANENT_HTTP,
                    retryable,
                    (retryable ? "Retryable" : "Permanent") + " redirect HTTP " + statusCode
            );
        }

        if (statusCode >= 400 && statusCode < 500) {
            return new FailureClassification(
                    FailureCategory.PERMANENT_HTTP,
                    false,
                    "Permanent client error HTTP " + statusCode
            );
        }

        return new FailureClassification(
                FailureCategory.TRANSIENT_HTTP,
                true,
                "Unexpected HTTP " + statusCode
        );
    }

    public FailureClassification classifyException(Throwable throwable) {
        if (throwable == null) {
            return new FailureClassification(
                    FailureCategory.NETWORK_TRANSIENT,
                    true,
                    "Unknown delivery failure"
            );
        }

        if (hasCause(throwable, IllegalArgumentException.class)
                || hasCause(throwable, MalformedURLException.class)
                || hasCause(throwable, URISyntaxException.class)) {
            return new FailureClassification(
                    FailureCategory.INVALID_DESTINATION,
                    false,
                    "Invalid destination URI: " + rootSimpleName(throwable)
            );
        }

        if ((hasCause(throwable, UnknownHostException.class)
                || hasCause(throwable, UnresolvedAddressException.class))
                && properties.treatUnknownHostAsPermanent()) {
            return new FailureClassification(
                    FailureCategory.INVALID_DESTINATION,
                    false,
                    "Invalid destination host: " + rootSimpleName(throwable)
            );
        }

        if (hasCause(throwable, SSLException.class) && properties.treatSslErrorsAsPermanent()) {
            return new FailureClassification(
                    FailureCategory.INVALID_DESTINATION,
                    false,
                    "TLS/SSL destination error: " + rootSimpleName(throwable)
            );
        }

        if (hasCause(throwable, HttpConnectTimeoutException.class)
                || hasCause(throwable, HttpTimeoutException.class)
                || hasCause(throwable, SocketTimeoutException.class)) {
            return new FailureClassification(
                    FailureCategory.NETWORK_TRANSIENT,
                    true,
                    "Connection or read timeout: " + rootSimpleName(throwable)
            );
        }

        if (hasCause(throwable, ConnectException.class)
                || hasCause(throwable, IOException.class)) {
            return new FailureClassification(
                    FailureCategory.NETWORK_TRANSIENT,
                    true,
                    "Network failure: " + rootSimpleName(throwable)
            );
        }

        return new FailureClassification(
                FailureCategory.NETWORK_TRANSIENT,
                true,
                "Unexpected failure: " + rootSimpleName(throwable)
        );
    }

    private boolean hasCause(Throwable throwable, Class<? extends Throwable> targetType) {
        Throwable current = throwable;
        int depth = 0;
        while (current != null && depth < 20) {
            if (targetType.isInstance(current)) {
                return true;
            }
            current = current.getCause();
            depth++;
        }
        return false;
    }

    private String rootSimpleName(Throwable throwable) {
        Throwable current = throwable;
        int depth = 0;
        while (current.getCause() != null && depth < 20) {
            current = current.getCause();
            depth++;
        }
        return current.getClass().getSimpleName();
    }
}
