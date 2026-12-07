
CREATE TABLE events (
    id UUID PRIMARY KEY,

    tenant_id UUID NOT NULL,

    event_type VARCHAR(120) NOT NULL,

    payload JSONB NOT NULL,

    status VARCHAR(20) NOT NULL,

    created_at TIMESTAMPTZ NOT NULL,

    CONSTRAINT fk_events_tenant
        FOREIGN KEY (tenant_id)
        REFERENCES tenants(id),

    CONSTRAINT chk_events_payload_object
        CHECK (jsonb_typeof(payload) = 'object'),

    CONSTRAINT chk_events_status
        CHECK (
            status IN (
                'ACCEPTED',
                'PROCESSING',
                'COMPLETED',
                'FAILED'
            )
        )
);

CREATE INDEX idx_events_tenant_created
    ON events (tenant_id, created_at DESC);

CREATE INDEX idx_events_tenant_type_created
    ON events (tenant_id, event_type, created_at DESC);
