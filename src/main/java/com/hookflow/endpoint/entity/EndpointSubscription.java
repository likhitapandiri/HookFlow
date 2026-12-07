
package com.hookflow.endpoint.entity;

import jakarta.persistence.*;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(
        name = "endpoint_subscriptions",
        uniqueConstraints = {
                @UniqueConstraint(
                        name = "uq_endpoint_event_type",
                        columnNames = {"endpoint_id", "event_type"}
                )
        }
)
public class EndpointSubscription {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "endpoint_id", nullable = false)
    private WebhookEndpoint endpoint;

    @Column(name = "event_type", nullable = false, length = 120)
    private String eventType;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected EndpointSubscription() {}

    public EndpointSubscription(
            WebhookEndpoint endpoint,
            String eventType,
            Instant createdAt
    ) {
        this.endpoint = endpoint;
        this.eventType = eventType;
        this.createdAt = createdAt;
    }

    public UUID getId() {
        return id;
    }

    public String getEventType() {
        return eventType;
    }

    public WebhookEndpoint getEndpoint() {
        return endpoint;
    }
}
