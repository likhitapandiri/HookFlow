
CREATE TABLE tenants (
    id UUID PRIMARY KEY,

    name VARCHAR(120) NOT NULL,

    status VARCHAR(20) NOT NULL DEFAULT 'ACTIVE',

    created_at TIMESTAMPTZ NOT NULL,

    CONSTRAINT chk_tenants_status
        CHECK (status IN ('ACTIVE', 'INACTIVE'))
);

CREATE INDEX idx_tenants_status
    ON tenants(status);
