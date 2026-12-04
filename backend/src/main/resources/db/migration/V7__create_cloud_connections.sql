
CREATE TABLE cloud_connections (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),

    organization_id UUID NOT NULL,
    created_by_user_id UUID NOT NULL,

    provider VARCHAR(20) NOT NULL DEFAULT 'AWS',

    connection_name VARCHAR(100) NOT NULL,

    role_arn VARCHAR(2048) NOT NULL,

    external_id VARCHAR(128) NOT NULL,

    region VARCHAR(50) NOT NULL,

    account_id VARCHAR(12),

    status VARCHAR(30) NOT NULL DEFAULT 'PENDING',

    last_verified_at TIMESTAMPTZ,

    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,

    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,

    CONSTRAINT fk_cloud_connections_organization
        FOREIGN KEY (organization_id)
        REFERENCES organizations(id)
        ON DELETE CASCADE,

    CONSTRAINT fk_cloud_connections_created_by
        FOREIGN KEY (created_by_user_id)
        REFERENCES users(id)
        ON DELETE RESTRICT,

    CONSTRAINT chk_cloud_connections_provider
        CHECK (provider = 'AWS'),

    CONSTRAINT chk_cloud_connections_status
        CHECK (status IN ('PENDING', 'ACTIVE', 'ERROR', 'DISCONNECTED')),

    CONSTRAINT chk_cloud_connections_account_id
        CHECK (account_id IS NULL OR account_id ~ '^[0-9]{12}$'),

    CONSTRAINT uk_org_cloud_role
        UNIQUE (organization_id, role_arn)
);

CREATE INDEX idx_cloud_connections_organization
    ON cloud_connections(organization_id);

CREATE INDEX idx_cloud_connections_status
    ON cloud_connections(status);