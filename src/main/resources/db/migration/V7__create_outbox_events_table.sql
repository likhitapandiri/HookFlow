CREATE TABLE outbox_events (
    id UUID PRIMARY KEY,

    delivery_id UUID NOT NULL,

    event_type VARCHAR(120) NOT NULL,

    payload JSONB NOT NULL,

    status VARCHAR(20) NOT NULL DEFAULT 'PENDING',

    publish_attempts INTEGER NOT NULL DEFAULT 0,

    next_attempt_at TIMESTAMPTZ,

    claimed_at TIMESTAMPTZ,

    lease_token UUID,

    lease_expires_at TIMESTAMPTZ,

    published_at TIMESTAMPTZ,

    last_error VARCHAR(2000),

    created_at TIMESTAMPTZ NOT NULL,

    CONSTRAINT fk_outbox_events_delivery
        FOREIGN KEY (delivery_id)
        REFERENCES deliveries(id),

    CONSTRAINT chk_outbox_events_status
        CHECK (status IN ('PENDING', 'PUBLISHED')),

    CONSTRAINT chk_outbox_events_payload_object
        CHECK (jsonb_typeof(payload) = 'object'),

    CONSTRAINT chk_outbox_events_publish_attempts
        CHECK (publish_attempts >= 0)
);

CREATE INDEX idx_outbox_events_pending
    ON outbox_events (next_attempt_at, created_at, id)
    WHERE status = 'PENDING';

CREATE INDEX idx_outbox_events_delivery_id
    ON outbox_events (delivery_id);
