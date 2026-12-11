CREATE TABLE cloud_findings (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),

    organization_id UUID NOT NULL,
    cloud_connection_id UUID NOT NULL,
    resource_id UUID,

    rule_id VARCHAR(100) NOT NULL,
    finding_type VARCHAR(80) NOT NULL,
    severity VARCHAR(20) NOT NULL,

    title VARCHAR(255) NOT NULL,
    description TEXT NOT NULL,

    status VARCHAR(20) NOT NULL DEFAULT 'OPEN',
    evidence JSONB NOT NULL DEFAULT '{}'::jsonb,

    first_detected_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    last_detected_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    last_evaluated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    resolved_at TIMESTAMPTZ,

    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,

    CONSTRAINT fk_cf_organization
        FOREIGN KEY (organization_id)
        REFERENCES organizations(id)
        ON DELETE CASCADE,

    CONSTRAINT fk_cf_connection
        FOREIGN KEY (cloud_connection_id)
        REFERENCES cloud_connections(id)
        ON DELETE CASCADE,

    CONSTRAINT fk_cf_resource
        FOREIGN KEY (resource_id)
        REFERENCES cloud_resources(id)
        ON DELETE CASCADE,

    CONSTRAINT chk_cf_severity
        CHECK (severity IN ('INFO', 'LOW', 'MEDIUM', 'HIGH', 'CRITICAL')),

    CONSTRAINT chk_cf_status
        CHECK (status IN ('OPEN', 'ACKNOWLEDGED', 'RESOLVED'))
);

CREATE UNIQUE INDEX uk_cf_active_resource_rule
    ON cloud_findings(cloud_connection_id, resource_id, rule_id)
    WHERE resource_id IS NOT NULL AND status IN ('OPEN', 'ACKNOWLEDGED');

CREATE UNIQUE INDEX uk_cf_active_connection_rule
    ON cloud_findings(cloud_connection_id, rule_id)
    WHERE resource_id IS NULL AND status IN ('OPEN', 'ACKNOWLEDGED');

CREATE INDEX idx_cf_org_status_severity
    ON cloud_findings(organization_id, status, severity);

CREATE INDEX idx_cf_conn_status
    ON cloud_findings(cloud_connection_id, status);

CREATE INDEX idx_cf_resource
    ON cloud_findings(resource_id)
    WHERE resource_id IS NOT NULL;

CREATE INDEX idx_cf_org_rule
    ON cloud_findings(organization_id, rule_id);

CREATE INDEX idx_cf_org_last_detected
    ON cloud_findings(organization_id, last_detected_at DESC);
