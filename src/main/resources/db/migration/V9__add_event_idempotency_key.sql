ALTER TABLE events
    ADD COLUMN idempotency_key VARCHAR(128),
    ADD COLUMN request_hash VARCHAR(64);

ALTER TABLE events
    ADD CONSTRAINT uq_events_tenant_idempotency_key
        UNIQUE (tenant_id, idempotency_key);
