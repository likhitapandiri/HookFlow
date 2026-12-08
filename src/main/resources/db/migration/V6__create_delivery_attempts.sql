
ALTER TABLE deliveries
    ADD COLUMN attempt_count INTEGER NOT NULL DEFAULT 0,
    ADD COLUMN max_attempts INTEGER NOT NULL DEFAULT 5,
    ADD COLUMN next_attempt_at TIMESTAMPTZ,
    ADD COLUMN last_attempt_at TIMESTAMPTZ;

ALTER TABLE deliveries
    ADD CONSTRAINT chk_deliveries_attempt_count
        CHECK (attempt_count >= 0),
    ADD CONSTRAINT chk_deliveries_max_attempts
        CHECK (max_attempts > 0),
    ADD CONSTRAINT chk_deliveries_attempt_limit
        CHECK (attempt_count <= max_attempts);

CREATE INDEX idx_deliveries_pending_retry
    ON deliveries (next_attempt_at, created_at, id)
    WHERE status = 'PENDING';

CREATE TABLE delivery_attempts (
    id UUID PRIMARY KEY,
    delivery_id UUID NOT NULL,
    attempt_number INTEGER NOT NULL,
    status VARCHAR(20) NOT NULL,
    started_at TIMESTAMPTZ NOT NULL,
    completed_at TIMESTAMPTZ,
    response_status INTEGER,
    response_body TEXT,
    error_message VARCHAR(2000),

    CONSTRAINT fk_delivery_attempts_delivery
        FOREIGN KEY (delivery_id) REFERENCES deliveries(id),

    CONSTRAINT uq_delivery_attempt_number
        UNIQUE (delivery_id, attempt_number),

    CONSTRAINT chk_delivery_attempt_number
        CHECK (attempt_number > 0),

    CONSTRAINT chk_delivery_attempt_status
        CHECK (status IN ('IN_PROGRESS', 'SUCCEEDED', 'FAILED')),

    CONSTRAINT chk_delivery_attempt_response_status
        CHECK (
            response_status IS NULL
            OR response_status BETWEEN 100 AND 599
        ),

    CONSTRAINT chk_delivery_attempt_timestamps
        CHECK (
            (status = 'IN_PROGRESS' AND completed_at IS NULL)
            OR
            (status IN ('SUCCEEDED', 'FAILED') AND completed_at IS NOT NULL)
        )
);

CREATE INDEX idx_delivery_attempts_delivery
    ON delivery_attempts (delivery_id, attempt_number DESC);
