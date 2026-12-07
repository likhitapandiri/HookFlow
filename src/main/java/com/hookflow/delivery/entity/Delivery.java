
package com.hookflow.delivery.entity;

import com.hookflow.endpoint.entity.WebhookEndpoint;
import com.hookflow.event.entity.Event;

import jakarta.persistence.*;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(
        name = "deliveries",
        uniqueConstraints = {
                @UniqueConstraint(
                        name = "uq_delivery_event_endpoint",
                        columnNames = {"event_id", "endpoint_id"}
                )
        }
)
public class Delivery {

    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "event_id", nullable = false, updatable = false)
    private Event event;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "endpoint_id", nullable = false, updatable = false)
    private WebhookEndpoint endpoint;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private DeliveryStatus status;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "claimed_at")
    private Instant claimedAt;

    @Column(name = "processed_at")
    private Instant processedAt;

    @Column(name = "response_status")
    private Integer responseStatus;

    @Column(name = "last_error", length = 2000)
    private String lastError;

    protected Delivery() {
        // Required by JPA
    }

    public Delivery(
            UUID id,
            Event event,
            WebhookEndpoint endpoint,
            Instant createdAt
    ) {
        this.id = id;
        this.event = event;
        this.endpoint = endpoint;
        this.status = DeliveryStatus.PENDING;
        this.createdAt = createdAt;
    }

    public void markProcessing(Instant now) {
        this.status = DeliveryStatus.PROCESSING;
        this.claimedAt = now;
        this.lastError = null;
    }

    public void markDelivered(
            Integer responseStatus,
            Instant now
    ) {
        this.status = DeliveryStatus.DELIVERED;
        this.responseStatus = responseStatus;
        this.processedAt = now;
        this.lastError = null;
    }

    public void markFailed(
            Integer responseStatus,
            String error,
            Instant now
    ) {
        this.status = DeliveryStatus.FAILED;
        this.responseStatus = responseStatus;
        this.lastError = truncate(error, 2000);
        this.processedAt = now;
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

    public Event getEvent() {
        return event;
    }

    public WebhookEndpoint getEndpoint() {
        return endpoint;
    }

    public DeliveryStatus getStatus() {
        return status;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getClaimedAt() {
        return claimedAt;
    }

    public Instant getProcessedAt() {
        return processedAt;
    }

    public Integer getResponseStatus() {
        return responseStatus;
    }

    public String getLastError() {
        return lastError;
    }
}
