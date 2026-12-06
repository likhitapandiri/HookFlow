package com.hookflow.tenant.entity;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "tenants")
public class Tenant {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(
            name = "name",
            nullable = false,
            length = 120
    )
    private String name;

    @Enumerated(EnumType.STRING)
    @Column(
            name = "status",
            nullable = false,
            length = 20
    )
    private TenantStatus status;

    @Column(
            name = "created_at",
            nullable = false,
            updatable = false
    )
    private Instant createdAt;

    protected Tenant() {
        // Required by JPA
    }

    public Tenant(String name, Instant createdAt) {
        this.name = name;
        this.status = TenantStatus.ACTIVE;
        this.createdAt = createdAt;
    }

    public UUID getId() {
        return id;
    }

    public String getName() {
        return name;
    }

    public TenantStatus getStatus() {
        return status;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public void activate() {
        this.status = TenantStatus.ACTIVE;
    }

    public void deactivate() {
        this.status = TenantStatus.INACTIVE;
    }

    public boolean isActive() {
        return this.status == TenantStatus.ACTIVE;
    }
}
