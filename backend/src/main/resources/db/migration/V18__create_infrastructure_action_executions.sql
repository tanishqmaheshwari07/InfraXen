CREATE TABLE infrastructure_action_executions (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),

    organization_id UUID NOT NULL,
    cloud_connection_id UUID NOT NULL,
    action_request_id UUID NOT NULL,
    triggered_by_user_id UUID NOT NULL,

    idempotency_key VARCHAR(128) NOT NULL,
    execution_status VARCHAR(30) NOT NULL,
    attempt_count INTEGER NOT NULL DEFAULT 0,

    action_type VARCHAR(80) NOT NULL,
    target_resource_id UUID,
    target_external_resource_id VARCHAR(255) NOT NULL,
    target_resource_type VARCHAR(50) NOT NULL,
    aws_account_id VARCHAR(12),
    aws_region VARCHAR(50) NOT NULL,

    snapshot_version INTEGER NOT NULL DEFAULT 1,
    snapshot_digest VARCHAR(64) NOT NULL,
    approved_parameters_snapshot JSONB NOT NULL DEFAULT '{}'::jsonb,

    worker_id VARCHAR(128),
    lease_expires_at TIMESTAMPTZ,

    verification_status VARCHAR(60),
    failure_code VARCHAR(80),
    failure_message VARCHAR(500),
    result_metadata JSONB NOT NULL DEFAULT '{}'::jsonb,

    queued_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    started_at TIMESTAMPTZ,
    completed_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,

    CONSTRAINT fk_iae_organization
        FOREIGN KEY (organization_id)
        REFERENCES organizations(id)
        ON DELETE CASCADE,

    CONSTRAINT fk_iae_connection
        FOREIGN KEY (cloud_connection_id)
        REFERENCES cloud_connections(id)
        ON DELETE CASCADE,

    CONSTRAINT fk_iae_action_request_org
        FOREIGN KEY (action_request_id, organization_id)
        REFERENCES infrastructure_action_requests(id, organization_id)
        ON DELETE CASCADE,

    CONSTRAINT fk_iae_target_resource
        FOREIGN KEY (target_resource_id)
        REFERENCES cloud_resources(id)
        ON DELETE SET NULL,

    CONSTRAINT fk_iae_triggered_by_user
        FOREIGN KEY (triggered_by_user_id)
        REFERENCES users(id)
        ON DELETE RESTRICT,

    CONSTRAINT uk_iae_org_idempotency
        UNIQUE (organization_id, idempotency_key),

    CONSTRAINT chk_iae_execution_status
        CHECK (execution_status IN (
            'QUEUED',
            'RUNNING',
            'SUCCEEDED',
            'FAILED',
            'TIMED_OUT',
            'UNKNOWN',
            'CANCELLED'
        )),

    CONSTRAINT chk_iae_action_type
        CHECK (action_type IN (
            'STOP_EC2_INSTANCE',
            'START_EC2_INSTANCE',
            'DELETE_EBS_VOLUME',
            'MODIFY_SECURITY_GROUP_INGRESS'
        )),

    CONSTRAINT chk_iae_attempt_count
        CHECK (attempt_count >= 0),

    CONSTRAINT chk_iae_idempotency_key_nonblank
        CHECK (char_length(btrim(idempotency_key)) > 0),

    CONSTRAINT chk_iae_snapshot_digest_len
        CHECK (char_length(btrim(snapshot_digest)) = 64)
);

CREATE UNIQUE INDEX uk_iae_active_request
    ON infrastructure_action_executions (action_request_id)
    WHERE execution_status IN ('QUEUED', 'RUNNING', 'SUCCEEDED', 'UNKNOWN');

CREATE INDEX idx_iae_org_conn_status
    ON infrastructure_action_executions (organization_id, cloud_connection_id, execution_status);

CREATE INDEX idx_iae_org_request
    ON infrastructure_action_executions (organization_id, action_request_id, created_at DESC);
