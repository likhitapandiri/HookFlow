package com.hookflow.delivery.classification;

public enum FailureCategory {
    SUCCESS,
    TRANSIENT_HTTP,
    PERMANENT_HTTP,
    NETWORK_TRANSIENT,
    INVALID_DESTINATION
}
