package com.hookflow.delivery.http;

public record WebhookHttpResult(
        int statusCode,
        String responseBody
) {
    public WebhookHttpResult(int statusCode) {
        this(statusCode, null);
    }

    public boolean isSuccessful() {
        return statusCode >= 200 && statusCode < 300;
    }
}
