
package com.hookflow.delivery.http;

public record WebhookHttpResult(
        int statusCode
) {
    public boolean isSuccessful() {
        return statusCode >= 200 && statusCode < 300;
    }
}
