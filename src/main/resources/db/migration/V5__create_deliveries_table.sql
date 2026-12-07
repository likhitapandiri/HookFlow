
CREATE TABLE deliveries (
    id UUID PRIMARY KEY,

    event_id UUID NOT NULL,

    endpoint_id UUID NOT NULL,

    status VARCHAR(20) NOT NULL DEFAULT 'PENDING',

    created_at TIMESTAMPTZ NOT NULL,

    claimed_at TIMESTAMPTZ,

    processed_at TIMESTAMPTZ,

    response_status INTEGER,

    last_error VARCHAR(2000),

    CONSTRAINT fk_deliveries_event
        FOREIGN KEY (event_id)
        REFERENCES events(id),

    CONSTRAINT fk_deliveries_endpoint
        FOREIGN KEY (endpoint_id)
        REFERENCES webhook_endpoints(id),

    CONSTRAINT uq_delivery_event_endpoint
        UNIQUE (event_id, endpoint_id),

    CONSTRAINT chk_delivery_status
        CHECK (
            status IN (
                'PENDING',
                'PROCESSING',
                'DELIVERED',
                'FAILED'
            )
        ),

    CONSTRAINT chk_delivery_response_status
        CHECK (
            response_status IS NULL
            OR response_status BETWEEN 100 AND 599
        )
);

CREATE INDEX idx_deliveries_pending
    ON deliveries (created_at, id)
    WHERE status = 'PENDING';

CREATE INDEX idx_deliveries_processing
    ON deliveries (claimed_at)
    WHERE status = 'PROCESSING';

CREATE INDEX idx_deliveries_event_id
    ON deliveries (event_id);

CREATE INDEX idx_deliveries_endpoint_created
    ON deliveries (endpoint_id, created_at DESC);
