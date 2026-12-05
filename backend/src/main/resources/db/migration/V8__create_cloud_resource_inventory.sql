CREATE TABLE cloud_resources (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),

    cloud_connection_id UUID NOT NULL,

    provider VARCHAR(20) NOT NULL,
    resource_type VARCHAR(50) NOT NULL,
    external_resource_id VARCHAR(255) NOT NULL,
    resource_name VARCHAR(255),

    region VARCHAR(50) NOT NULL,
    status VARCHAR(50),

    details JSONB NOT NULL DEFAULT '{}'::jsonb,

    discovered_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,

    CONSTRAINT fk_cloud_resources_connection
        FOREIGN KEY (cloud_connection_id)
        REFERENCES cloud_connections(id)
        ON DELETE CASCADE,

    CONSTRAINT chk_cloud_resources_provider
        CHECK (provider IN ('AWS', 'AZURE', 'GCP')),

    CONSTRAINT uk_cloud_resource_identity
        UNIQUE (
            cloud_connection_id,
            resource_type,
            external_resource_id
        )
);

CREATE INDEX idx_cloud_resources_connection
    ON cloud_resources(cloud_connection_id);

CREATE INDEX idx_cloud_resources_type
    ON cloud_resources(resource_type);

CREATE INDEX idx_cloud_resources_region
    ON cloud_resources(region);

CREATE INDEX idx_cloud_resources_status
    ON cloud_resources(status);
