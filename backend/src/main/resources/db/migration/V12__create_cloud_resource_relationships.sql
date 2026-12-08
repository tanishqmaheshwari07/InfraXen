CREATE TABLE cloud_resource_relationships (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),

    organization_id UUID NOT NULL,
    cloud_connection_id UUID NOT NULL,
    source_resource_id UUID NOT NULL,
    target_resource_id UUID NOT NULL,

    relationship_type VARCHAR(50) NOT NULL,
    metadata JSONB NOT NULL DEFAULT '{}'::jsonb,

    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,

    CONSTRAINT fk_crr_organization
        FOREIGN KEY (organization_id)
        REFERENCES organizations(id)
        ON DELETE CASCADE,

    CONSTRAINT fk_crr_connection
        FOREIGN KEY (cloud_connection_id)
        REFERENCES cloud_connections(id)
        ON DELETE CASCADE,

    CONSTRAINT fk_crr_source_resource
        FOREIGN KEY (source_resource_id)
        REFERENCES cloud_resources(id)
        ON DELETE CASCADE,

    CONSTRAINT fk_crr_target_resource
        FOREIGN KEY (target_resource_id)
        REFERENCES cloud_resources(id)
        ON DELETE CASCADE,

    CONSTRAINT chk_crr_no_self_loop
        CHECK (source_resource_id <> target_resource_id),

    CONSTRAINT uk_crr_edge
        UNIQUE (
            cloud_connection_id,
            source_resource_id,
            target_resource_id,
            relationship_type
        )
);

CREATE INDEX idx_crr_org_conn
    ON cloud_resource_relationships(organization_id, cloud_connection_id);

CREATE INDEX idx_crr_source
    ON cloud_resource_relationships(source_resource_id);

CREATE INDEX idx_crr_target
    ON cloud_resource_relationships(target_resource_id);
