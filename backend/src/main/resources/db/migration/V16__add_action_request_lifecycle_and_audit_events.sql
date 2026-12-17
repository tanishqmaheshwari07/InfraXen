ALTER TABLE infrastructure_action_requests
    ADD COLUMN lifecycle_status VARCHAR(30) NOT NULL DEFAULT 'PLANNED';

ALTER TABLE infrastructure_action_requests
    ADD CONSTRAINT chk_iar_lifecycle_status
        CHECK (lifecycle_status IN ('PLANNED', 'CANCELLED', 'EXPIRED'));

ALTER TABLE infrastructure_action_requests
    ADD CONSTRAINT uk_iar_id_organization
        UNIQUE (id, organization_id);

CREATE INDEX idx_iar_org_conn_lifecycle
    ON infrastructure_action_requests(organization_id, cloud_connection_id, lifecycle_status);

ALTER TABLE infrastructure_action_audit_events
    DROP CONSTRAINT chk_iaae_event_type;

ALTER TABLE infrastructure_action_audit_events
    ADD CONSTRAINT chk_iaae_event_type
        CHECK (event_type IN (
            'ACTION_REQUEST_CREATED',
            'ACTION_REQUEST_CANCELLED',
            'ACTION_REQUEST_EXPIRED',
            'DRY_RUN_VALIDATED',
            'APPROVAL_REQUESTED',
            'APPROVAL_GRANTED',
            'APPROVAL_REJECTED',
            'APPROVAL_EXPIRED',
            'APPROVAL_CANCELLED'
        ));

ALTER TABLE infrastructure_action_audit_events
    ADD CONSTRAINT fk_iaae_action_request_org
        FOREIGN KEY (action_request_id, organization_id)
        REFERENCES infrastructure_action_requests(id, organization_id)
        ON DELETE CASCADE;
