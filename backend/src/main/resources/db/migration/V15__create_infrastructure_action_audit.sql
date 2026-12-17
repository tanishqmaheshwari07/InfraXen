CREATE TABLE infrastructure_action_requests (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),

    organization_id UUID NOT NULL,
    cloud_connection_id UUID NOT NULL,
    target_resource_id UUID,

    target_external_resource_id VARCHAR(255) NOT NULL,
    target_resource_type VARCHAR(50) NOT NULL,
    action_type VARCHAR(80) NOT NULL,
    requested_by_user_id UUID NOT NULL,

    plan_status VARCHAR(40) NOT NULL,
    dry_run BOOLEAN NOT NULL DEFAULT TRUE,
    execution_supported BOOLEAN NOT NULL DEFAULT FALSE,

    approval_required BOOLEAN NOT NULL DEFAULT TRUE,
    approval_status VARCHAR(40) NOT NULL,
    minimum_approver_role VARCHAR(20),
    minimum_executor_role VARCHAR(20) NOT NULL DEFAULT 'ADMIN',
    self_approval_prohibited BOOLEAN NOT NULL DEFAULT TRUE,

    destructive BOOLEAN NOT NULL DEFAULT FALSE,
    disruptive BOOLEAN NOT NULL DEFAULT FALSE,
    security_sensitive BOOLEAN NOT NULL DEFAULT FALSE,

    sanitized_parameters JSONB NOT NULL DEFAULT '{}'::jsonb,
    summary VARCHAR(500) NOT NULL,
    approval_reason VARCHAR(500),

    expires_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,

    CONSTRAINT fk_iar_organization
        FOREIGN KEY (organization_id)
        REFERENCES organizations(id)
        ON DELETE CASCADE,

    CONSTRAINT fk_iar_connection
        FOREIGN KEY (cloud_connection_id)
        REFERENCES cloud_connections(id)
        ON DELETE CASCADE,

    CONSTRAINT fk_iar_target_resource
        FOREIGN KEY (target_resource_id)
        REFERENCES cloud_resources(id)
        ON DELETE SET NULL,

    CONSTRAINT fk_iar_requested_by_user
        FOREIGN KEY (requested_by_user_id)
        REFERENCES users(id)
        ON DELETE RESTRICT,

    CONSTRAINT chk_iar_action_type
        CHECK (action_type IN (
            'STOP_EC2_INSTANCE',
            'START_EC2_INSTANCE',
            'DELETE_EBS_VOLUME',
            'MODIFY_SECURITY_GROUP_INGRESS'
        )),

    CONSTRAINT chk_iar_plan_status
        CHECK (plan_status IN (
            'VALIDATED_DRY_RUN',
            'PRECONDITION_FAILED',
            'INVALID_REQUEST'
        )),

    CONSTRAINT chk_iar_approval_status
        CHECK (approval_status IN (
            'NOT_REQUIRED',
            'REQUIRED',
            'PENDING',
            'APPROVED',
            'REJECTED',
            'EXPIRED',
            'CANCELLED'
        )),

    CONSTRAINT chk_iar_min_approver_role
        CHECK (minimum_approver_role IS NULL OR minimum_approver_role IN ('OWNER', 'ADMIN', 'MEMBER')),

    CONSTRAINT chk_iar_min_executor_role
        CHECK (minimum_executor_role IN ('OWNER', 'ADMIN', 'MEMBER'))
);

CREATE INDEX idx_iar_org_created
    ON infrastructure_action_requests(organization_id, created_at DESC);

CREATE INDEX idx_iar_org_conn_approval
    ON infrastructure_action_requests(organization_id, cloud_connection_id, approval_status);

CREATE INDEX idx_iar_org_resource
    ON infrastructure_action_requests(organization_id, target_resource_id)
    WHERE target_resource_id IS NOT NULL;

CREATE INDEX idx_iar_org_requester
    ON infrastructure_action_requests(organization_id, requested_by_user_id);

CREATE TABLE infrastructure_action_audit_events (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),

    organization_id UUID NOT NULL,
    action_request_id UUID NOT NULL,
    actor_user_id UUID,

    event_type VARCHAR(60) NOT NULL,
    previous_state VARCHAR(40),
    new_state VARCHAR(40) NOT NULL,
    event_details JSONB NOT NULL DEFAULT '{}'::jsonb,

    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,

    CONSTRAINT fk_iaae_organization
        FOREIGN KEY (organization_id)
        REFERENCES organizations(id)
        ON DELETE CASCADE,

    CONSTRAINT fk_iaae_action_request
        FOREIGN KEY (action_request_id)
        REFERENCES infrastructure_action_requests(id)
        ON DELETE CASCADE,

    CONSTRAINT fk_iaae_actor_user
        FOREIGN KEY (actor_user_id)
        REFERENCES users(id)
        ON DELETE SET NULL,

    CONSTRAINT chk_iaae_event_type
        CHECK (event_type IN (
            'DRY_RUN_VALIDATED',
            'APPROVAL_REQUESTED',
            'APPROVAL_GRANTED',
            'APPROVAL_REJECTED',
            'APPROVAL_EXPIRED',
            'APPROVAL_CANCELLED'
        ))
);

CREATE INDEX idx_iaae_org_request_created
    ON infrastructure_action_audit_events(organization_id, action_request_id, created_at ASC);

CREATE INDEX idx_iaae_org_created
    ON infrastructure_action_audit_events(organization_id, created_at DESC);
