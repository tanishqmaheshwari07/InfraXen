CREATE TABLE cloud_health_snapshots (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),

    organization_id UUID NOT NULL,
    cloud_connection_id UUID NOT NULL,
    sync_run_id UUID NOT NULL,

    recorded_at TIMESTAMPTZ NOT NULL,
    risk_score INTEGER NOT NULL,
    risk_level VARCHAR(20) NOT NULL,

    active_resources_count BIGINT NOT NULL DEFAULT 0,
    stale_resources_count BIGINT NOT NULL DEFAULT 0,
    deleted_resources_count BIGINT NOT NULL DEFAULT 0,

    active_findings_count BIGINT NOT NULL DEFAULT 0,
    open_findings_count BIGINT NOT NULL DEFAULT 0,
    acknowledged_findings_count BIGINT NOT NULL DEFAULT 0,
    resolved_findings_count BIGINT NOT NULL DEFAULT 0,

    critical_findings_count BIGINT NOT NULL DEFAULT 0,
    high_findings_count BIGINT NOT NULL DEFAULT 0,
    medium_findings_count BIGINT NOT NULL DEFAULT 0,
    low_findings_count BIGINT NOT NULL DEFAULT 0,
    info_findings_count BIGINT NOT NULL DEFAULT 0,

    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,

    CONSTRAINT fk_chs_organization
        FOREIGN KEY (organization_id)
        REFERENCES organizations(id)
        ON DELETE CASCADE,

    CONSTRAINT fk_chs_connection
        FOREIGN KEY (cloud_connection_id)
        REFERENCES cloud_connections(id)
        ON DELETE CASCADE,

    CONSTRAINT fk_chs_sync_run
        FOREIGN KEY (sync_run_id)
        REFERENCES cloud_sync_history(id)
        ON DELETE CASCADE,

    CONSTRAINT uk_chs_sync_run
        UNIQUE (sync_run_id),

    CONSTRAINT chk_chs_risk_score
        CHECK (risk_score >= 0 AND risk_score <= 100),

    CONSTRAINT chk_chs_risk_level
        CHECK (risk_level IN ('LOW', 'MODERATE', 'HIGH', 'CRITICAL'))
);

CREATE INDEX idx_chs_org_recorded
    ON cloud_health_snapshots(organization_id, recorded_at DESC);

CREATE INDEX idx_chs_org_conn_recorded
    ON cloud_health_snapshots(organization_id, cloud_connection_id, recorded_at DESC);
