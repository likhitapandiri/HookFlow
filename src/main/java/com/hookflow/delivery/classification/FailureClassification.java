package com.hookflow.delivery.classification;

public record FailureClassification(
        FailureCategory category,
        boolean retryable,
        String reason
) {
    public boolean isSuccess() {
        return category == FailureCategory.SUCCESS;
    }
}
