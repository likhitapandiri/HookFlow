
package com.hookflow.delivery.entity;

import jakarta.persistence.*;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(
        name = "delivery_attempts",
        uniqueConstraints = @UniqueConstraint(
                name = "uq_delivery_attempt_number",
                columnNames = {"delivery_id", "attempt_number"}
        )
)
public class DeliveryAttempt {

    @Id
    @Column(nullable = false, updatable = false)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(
            name = "delivery_id",
            nullable = false,
            updatable = false
    )
    private Delivery delivery;

    @Column(name = "attempt_number", nullable = false, updatable = false)
    private int attemptNumber;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private DeliveryAttemptStatus status;

    @Column(name = "started_at", nullable = false, updatable = false)
    private Instant startedAt;

    @Column(name = "completed_at")
    private Instant completedAt;

    @Column(name = "response_status")
    private Integer responseStatus;

    @Column(name = "response_body", columnDefinition = "TEXT")
    private String responseBody;

    @Column(name = "error_message", length = 2000)
    private String errorMessage;

    protected DeliveryAttempt() {
    }

    public DeliveryAttempt(
            UUID id,
            Delivery delivery,
            int attemptNumber,
            Instant startedAt
    ) {
        this.id = id;
        this.delivery = delivery;
        this.attemptNumber = attemptNumber;
        this.startedAt = startedAt;
        this.status = DeliveryAttemptStatus.IN_PROGRESS;
    }

    public void markSucceeded(
            int responseStatus,
            String responseBody,
            Instant completedAt
    ) {
        if (status != DeliveryAttemptStatus.IN_PROGRESS) {
            throw new IllegalStateException(
                    "Only an in-progress attempt can succeed"
            );
        }

        this.status = DeliveryAttemptStatus.SUCCEEDED;
        this.responseStatus = responseStatus;
        this.responseBody = truncate(responseBody, 4000);
        this.completedAt = completedAt;
        this.errorMessage = null;
    }

    public void markFailed(
            Integer responseStatus,
            String responseBody,
            String errorMessage,
            Instant completedAt
    ) {
        if (status != DeliveryAttemptStatus.IN_PROGRESS) {
            throw new IllegalStateException(
                    "Only an in-progress attempt can fail"
            );
        }

        this.status = DeliveryAttemptStatus.FAILED;
        this.responseStatus = responseStatus;
        this.responseBody = truncate(responseBody, 4000);
        this.errorMessage = truncate(errorMessage, 2000);
        this.completedAt = completedAt;
    }

    private String truncate(String value, int maxLength) {
        if (value == null || value.length() <= maxLength) {
            return value;
        }

        return value.substring(0, maxLength);
    }

    public UUID getId() {
        return id;
    }

    public Delivery getDelivery() {
        return delivery;
    }

    public int getAttemptNumber() {
        return attemptNumber;
    }

    public DeliveryAttemptStatus getStatus() {
        return status;
    }

    public Instant getStartedAt() {
        return startedAt;
    }

    public Instant getCompletedAt() {
        return completedAt;
    }

    public Integer getResponseStatus() {
        return responseStatus;
    }

    public String getResponseBody() {
        return responseBody;
    }

    public String getErrorMessage() {
        return errorMessage;
    }
}
