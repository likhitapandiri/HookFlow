package com.hookflow.delivery.service;

/**
 * Thrown when a worker attempts to execute or finalize a delivery using a
 * lease token that has expired or been reclaimed by another worker.
 */
public class StaleDeliveryLeaseException extends IllegalStateException {

    public StaleDeliveryLeaseException(String message) {
        super(message);
    }
}
