ALTER TABLE cloud_resources
    ADD COLUMN lifecycle_status VARCHAR(20) NOT NULL DEFAULT 'ACTIVE',
    ADD COLUMN last_seen_at TIMESTAMPTZ,
    ADD COLUMN last_sync_run_id UUID;

UPDATE cloud_resources
SET last_seen_at = discovered_at
WHERE last_seen_at IS NULL;

ALTER TABLE cloud_resources
    ADD CONSTRAINT chk_cloud_resources_lifecycle_status
        CHECK (lifecycle_status IN ('ACTIVE', 'STALE', 'DELETED'));

CREATE INDEX idx_cloud_resources_lifecycle_status
    ON cloud_resources(lifecycle_status);

CREATE INDEX idx_cloud_resources_conn_lifecycle
    ON cloud_resources(cloud_connection_id, lifecycle_status);

CREATE TABLE cloud_sync_history (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    cloud_connection_id UUID NOT NULL,
    organization_id UUID NOT NULL,
    initiated_by_user_id UUID,
    started_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    completed_at TIMESTAMPTZ,
    sync_status VARCHAR(30) NOT NULL,
    discovered_count INTEGER NOT NULL DEFAULT 0,
    created_count INTEGER NOT NULL DEFAULT 0,
    updated_count INTEGER NOT NULL DEFAULT 0,
    stale_count INTEGER NOT NULL DEFAULT 0,
    error_summary VARCHAR(500),

    CONSTRAINT fk_cloud_sync_history_connection
        FOREIGN KEY (cloud_connection_id)
        REFERENCES cloud_connections(id)
        ON DELETE CASCADE,

    CONSTRAINT fk_cloud_sync_history_organization
        FOREIGN KEY (organization_id)
        REFERENCES organizations(id)
        ON DELETE CASCADE,

    CONSTRAINT fk_cloud_sync_history_user
        FOREIGN KEY (initiated_by_user_id)
        REFERENCES users(id)
        ON DELETE SET NULL,

    CONSTRAINT chk_cloud_sync_history_status
        CHECK (sync_status IN ('IN_PROGRESS', 'SUCCESS', 'FAILED'))
);

CREATE INDEX idx_cloud_sync_history_conn_started
    ON cloud_sync_history(cloud_connection_id, started_at DESC);

CREATE INDEX idx_cloud_sync_history_org
    ON cloud_sync_history(organization_id);
