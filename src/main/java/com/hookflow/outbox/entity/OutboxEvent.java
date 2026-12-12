package com.hookflow.outbox.entity;

import jakarta.persistence.*;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import tools.jackson.databind.JsonNode;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "outbox_events")
public class OutboxEvent {

    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "delivery_id", nullable = false, updatable = false)
    private UUID deliveryId;

    @Column(name = "event_type", nullable = false, length = 120)
    private String eventType;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "payload", nullable = false, columnDefinition = "jsonb")
    private JsonNode payload;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private OutboxStatus status;

    @Column(name = "publish_attempts", nullable = false)
    private int publishAttempts;

    @Column(name = "next_attempt_at")
    private Instant nextAttemptAt;

    @Column(name = "claimed_at")
    private Instant claimedAt;

    @Column(name = "lease_token")
    private UUID leaseToken;

    @Column(name = "lease_expires_at")
    private Instant leaseExpiresAt;

    @Column(name = "published_at")
    private Instant publishedAt;

    @Column(name = "last_error", length = 2000)
    private String lastError;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Version
    @Column(name = "version", nullable = false)
    private long version;

    protected OutboxEvent() {
        // Required by JPA
    }

    public OutboxEvent(
            UUID id,
            UUID deliveryId,
            String eventType,
            JsonNode payload,
            Instant createdAt
    ) {
        this.id = id;
        this.deliveryId = deliveryId;
        this.eventType = eventType;
        this.payload = payload;
        this.status = OutboxStatus.PENDING;
        this.publishAttempts = 0;
        this.createdAt = createdAt;
    }

    public void claimForPublish(UUID leaseToken, Instant now, Instant leaseExpiresAt) {
        if (status != OutboxStatus.PENDING) {
            throw new IllegalStateException("Only PENDING outbox events can be claimed");
        }
        if (leaseToken == null) {
            throw new IllegalArgumentException("Lease token is required");
        }
        this.leaseToken = leaseToken;
        this.claimedAt = now;
        this.leaseExpiresAt = leaseExpiresAt;
        this.publishAttempts++;
    }

    public void markPublished(UUID expectedLeaseToken, Instant now) {
        if (status != OutboxStatus.PENDING) {
            throw new IllegalStateException("Only PENDING outbox events can be marked published");
        }
        if (this.leaseToken != null && !this.leaseToken.equals(expectedLeaseToken)) {
            throw new IllegalStateException("Lease token mismatch for outbox event " + id);
        }
        this.status = OutboxStatus.PUBLISHED;
        this.publishedAt = now;
        this.leaseToken = null;
        this.leaseExpiresAt = null;
        this.nextAttemptAt = null;
        this.lastError = null;
    }

    public void recordPublishFailure(UUID expectedLeaseToken, String error, Instant nextAttemptAt) {
        if (status != OutboxStatus.PENDING) {
            throw new IllegalStateException("Only PENDING outbox events can record publish failures");
        }
        if (this.leaseToken != null && !this.leaseToken.equals(expectedLeaseToken)) {
            throw new IllegalStateException("Lease token mismatch for outbox event " + id);
        }
        this.lastError = truncate(error, 2000);
        this.nextAttemptAt = nextAttemptAt;
        this.leaseToken = null;
        this.leaseExpiresAt = null;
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

    public UUID getDeliveryId() {
        return deliveryId;
    }

    public String getEventType() {
        return eventType;
    }

    public JsonNode getPayload() {
        return payload;
    }

    public OutboxStatus getStatus() {
        return status;
    }

    public int getPublishAttempts() {
        return publishAttempts;
    }

    public Instant getNextAttemptAt() {
        return nextAttemptAt;
    }

    public Instant getClaimedAt() {
        return claimedAt;
    }

    public UUID getLeaseToken() {
        return leaseToken;
    }

    public Instant getLeaseExpiresAt() {
        return leaseExpiresAt;
    }

    public Instant getPublishedAt() {
        return publishedAt;
    }

    public String getLastError() {
        return lastError;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public long getVersion() {
        return version;
    }
}
