
package com.hookflow.endpoint.entity;

import com.hookflow.tenant.entity.Tenant;

import jakarta.persistence.*;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "webhook_endpoints")
public class WebhookEndpoint {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "tenant_id", nullable = false)
    private Tenant tenant;

    @Column(nullable = false, length = 2048)
    private String url;

    @Column(length = 255)
    private String description;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private EndpointStatus status;

    @Column(name = "timeout_ms", nullable = false)
    private int timeoutMs;

    @Column(
            name = "signing_secret_encrypted",
            nullable = false,
            length = 512
    )
    private String signingSecretEncrypted;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Version
    @Column(name = "version", nullable = false)
    private long version;

    protected WebhookEndpoint() {}

    public WebhookEndpoint(
            Tenant tenant,
            String url,
            String description,
            int timeoutMs,
            String signingSecretEncrypted,
            Instant now
    ) {
        this.tenant = tenant;
        this.url = url;
        this.description = description;
        this.timeoutMs = timeoutMs;
        this.signingSecretEncrypted = signingSecretEncrypted;
        this.status = EndpointStatus.ACTIVE;
        this.createdAt = now;
        this.updatedAt = now;
    }

    public void updateConfiguration(
            String url,
            String description,
            int timeoutMs,
            Instant now
    ) {
        this.url = url;
        this.description = description;
        this.timeoutMs = timeoutMs;
        this.updatedAt = now;
    }

    public void deactivate(Instant now) {
        this.status = EndpointStatus.INACTIVE;
        this.updatedAt = now;
    }

    public void activate(Instant now) {
        this.status = EndpointStatus.ACTIVE;
        this.updatedAt = now;
    }

    public boolean isActive() {
        return status == EndpointStatus.ACTIVE;
    }

    public UUID getId() {
        return id;
    }

    public Tenant getTenant() {
        return tenant;
    }

    public String getUrl() {
        return url;
    }

    public String getDescription() {
        return description;
    }

    public EndpointStatus getStatus() {
        return status;
    }

    public int getTimeoutMs() {
        return timeoutMs;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public void rotateSigningSecret(
            String encryptedSecret,
            Instant now
    ) {
        this.signingSecretEncrypted = encryptedSecret;
        this.updatedAt = now;
    }

    public long getVersion() {
        return version;
    }
}
