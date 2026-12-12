ALTER TABLE deliveries
    ADD COLUMN lease_token UUID,
    ADD COLUMN lease_expires_at TIMESTAMPTZ,
    ADD COLUMN claimed_by VARCHAR(100);

CREATE INDEX idx_deliveries_expired_lease
    ON deliveries (lease_expires_at, id)
    WHERE status = 'PROCESSING' AND lease_expires_at IS NOT NULL;
