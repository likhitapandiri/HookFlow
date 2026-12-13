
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

    @Column(name = "attempt_count", nullable = false)
    private int attemptCount;

    @Column(name = "max_attempts", nullable = false)
    private int maxAttempts = 5;

    @Column(name = "next_attempt_at")
    private Instant nextAttemptAt;

    @Column(name = "last_attempt_at")
    private Instant lastAttemptAt;

    @Column(name = "lease_token")
    private UUID leaseToken;

    @Column(name = "lease_expires_at")
    private Instant leaseExpiresAt;

    @Column(name = "claimed_by", length = 100)
    private String claimedBy;

    @Version
    @Column(name = "version", nullable = false)
    private long version;

    protected Delivery() {
        // Required by JPA
    }

    public Delivery(
            UUID id,
            Event event,
            WebhookEndpoint endpoint,
            Instant createdAt
    ) {
        this(id, event, endpoint, 5, createdAt);
    }

    public Delivery(
            UUID id,
            Event event,
            WebhookEndpoint endpoint,
            int maxAttempts,
            Instant createdAt
    ) {
        if (maxAttempts <= 0) {
            throw new IllegalArgumentException("maxAttempts must be greater than zero");
        }
        this.id = id;
        this.event = event;
        this.endpoint = endpoint;
        this.status = DeliveryStatus.PENDING;
        this.maxAttempts = maxAttempts;
        this.createdAt = createdAt;
    }

    public void markProcessing(Instant now) {
        claimWithLease(UUID.randomUUID(), "local-worker", now, now.plusSeconds(45));
    }

    public boolean isTerminal() {
        return status == DeliveryStatus.DELIVERED || status == DeliveryStatus.FAILED;
    }

    private void ensureNotTerminal() {
        if (isTerminal()) {
            throw new IllegalStateException(
                    "Terminal delivery state " + status + " cannot be modified or reset"
            );
        }
    }

    public void claimWithLease(
            UUID leaseToken,
            String workerId,
            Instant now,
            Instant leaseExpiresAt
    ) {
        ensureNotTerminal();
        if (status != DeliveryStatus.PENDING) {
            throw new IllegalStateException(
                    "Only pending deliveries can be processed"
            );
        }
        if (leaseToken == null) {
            throw new IllegalArgumentException("Lease token is required");
        }
        if (leaseExpiresAt == null || !leaseExpiresAt.isAfter(now)) {
            throw new IllegalArgumentException("Lease expiration must be after claim time");
        }

        this.status = DeliveryStatus.PROCESSING;
        this.claimedAt = now;
        this.claimedBy = truncate(workerId, 100);
        this.leaseToken = leaseToken;
        this.leaseExpiresAt = leaseExpiresAt;
        this.nextAttemptAt = null;
        this.lastError = null;
    }

    public boolean hasActiveLease(UUID expectedLeaseToken) {
        return status == DeliveryStatus.PROCESSING
                && expectedLeaseToken != null
                && expectedLeaseToken.equals(this.leaseToken);
    }

    public void recoverExpiredLease(
            Instant now,
            Instant nextAttemptAt,
            String error
    ) {
        ensureNotTerminal();
        if (status != DeliveryStatus.PROCESSING) {
            throw new IllegalStateException(
                    "Only PROCESSING deliveries can recover from an expired lease"
            );
        }

        this.leaseToken = null;
        this.leaseExpiresAt = null;
        this.claimedBy = null;
        this.lastError = truncate(error, 2000);

        if (attemptCount < maxAttempts) {
            this.status = DeliveryStatus.PENDING;
            this.nextAttemptAt = nextAttemptAt;
            this.processedAt = null;
        } else {
            this.status = DeliveryStatus.FAILED;
            this.nextAttemptAt = null;
            this.processedAt = now;
        }
    }

    public void markDelivered(
            Integer responseStatus,
            Instant now
    ) {
        ensureNotTerminal();
        if (status != DeliveryStatus.PROCESSING) {
            throw new IllegalStateException(
                    "Delivery must be PROCESSING before marking it delivered"
            );
        }

        this.status = DeliveryStatus.DELIVERED;
        this.responseStatus = responseStatus;
        this.lastError = null;
        this.nextAttemptAt = null;
        this.leaseToken = null;
        this.leaseExpiresAt = null;
        this.claimedBy = null;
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

    public int beginAttempt(Instant now) {
        ensureNotTerminal();
        if (status != DeliveryStatus.PROCESSING) {
            throw new IllegalStateException(
                    "Delivery must be PROCESSING before an attempt starts"
            );
        }

        if (attemptCount >= maxAttempts) {
            throw new IllegalStateException(
                    "Maximum delivery attempts reached"
            );
        }

        attemptCount++;
        lastAttemptAt = now;

        return attemptCount;
    }

    public void scheduleRetry(
            Integer responseStatus,
            String error,
            Instant nextAttemptAt
    ) {
        ensureNotTerminal();
        if (status != DeliveryStatus.PROCESSING) {
            throw new IllegalStateException(
                    "Delivery must be PROCESSING before scheduling a retry"
            );
        }

        this.status = DeliveryStatus.PENDING;
        this.responseStatus = responseStatus;
        this.lastError = truncate(error, 2000);
        this.nextAttemptAt = nextAttemptAt;
        this.leaseToken = null;
        this.leaseExpiresAt = null;
        this.claimedBy = null;
        this.processedAt = null;
    }

    public void markPermanentlyFailed(
            Integer responseStatus,
            String error,
            Instant now
    ) {
        ensureNotTerminal();
        if (status != DeliveryStatus.PROCESSING) {
            throw new IllegalStateException(
                    "Delivery must be PROCESSING before marking it failed"
            );
        }

        this.status = DeliveryStatus.FAILED;
        this.responseStatus = responseStatus;
        this.lastError = truncate(error, 2000);
        this.nextAttemptAt = null;
        this.leaseToken = null;
        this.leaseExpiresAt = null;
        this.claimedBy = null;
        this.processedAt = now;
    }

    public int getAttemptCount() {
        return attemptCount;
    }

    public int getMaxAttempts() {
        return maxAttempts;
    }

    public Instant getNextAttemptAt() {
        return nextAttemptAt;
    }

    public Instant getLastAttemptAt() {
        return lastAttemptAt;
    }

    public UUID getLeaseToken() {
        return leaseToken;
    }

    public Instant getLeaseExpiresAt() {
        return leaseExpiresAt;
    }

    public String getClaimedBy() {
        return claimedBy;
    }

    public long getVersion() {
        return version;
    }
}
