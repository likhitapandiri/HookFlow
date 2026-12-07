
CREATE TABLE webhook_endpoints (
    id UUID PRIMARY KEY,

    tenant_id UUID NOT NULL,

    url VARCHAR(2048) NOT NULL,

    description VARCHAR(255),

    status VARCHAR(20) NOT NULL DEFAULT 'ACTIVE',

    timeout_ms INTEGER NOT NULL DEFAULT 5000,

    signing_secret_encrypted VARCHAR(512) NOT NULL,

    created_at TIMESTAMPTZ NOT NULL,

    updated_at TIMESTAMPTZ NOT NULL,

    CONSTRAINT fk_webhook_endpoints_tenant
        FOREIGN KEY (tenant_id)
        REFERENCES tenants(id),

    CONSTRAINT chk_webhook_endpoint_status
        CHECK (status IN ('ACTIVE', 'INACTIVE')),

    CONSTRAINT chk_webhook_endpoint_timeout
        CHECK (timeout_ms BETWEEN 1000 AND 30000)
);

CREATE INDEX idx_webhook_endpoints_tenant_id
    ON webhook_endpoints(tenant_id);

CREATE INDEX idx_webhook_endpoints_tenant_status
    ON webhook_endpoints(tenant_id, status);


CREATE TABLE endpoint_subscriptions (
    id UUID PRIMARY KEY,

    endpoint_id UUID NOT NULL,

    event_type VARCHAR(120) NOT NULL,

    created_at TIMESTAMPTZ NOT NULL,

    CONSTRAINT fk_endpoint_subscriptions_endpoint
        FOREIGN KEY (endpoint_id)
        REFERENCES webhook_endpoints(id),

    CONSTRAINT uq_endpoint_event_type
        UNIQUE (endpoint_id, event_type)
);

CREATE INDEX idx_endpoint_subscriptions_event_type
    ON endpoint_subscriptions(event_type);
