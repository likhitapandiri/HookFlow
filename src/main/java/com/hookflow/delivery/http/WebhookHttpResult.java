package com.hookflow.delivery.http;

public record WebhookHttpResult(
        int statusCode,
        String responseBody,
        String retryAfterHeader
) {
    public WebhookHttpResult(int statusCode) {
        this(statusCode, null, null);
    }

    public WebhookHttpResult(int statusCode, String responseBody) {
        this(statusCode, responseBody, null);
    }

    public boolean isSuccessful() {
        return statusCode >= 200 && statusCode < 300;
    }
}
