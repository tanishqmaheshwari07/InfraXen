ALTER TABLE infrastructure_action_audit_events
    ADD COLUMN execution_id UUID,
    ADD COLUMN dedup_key VARCHAR(160);

ALTER TABLE infrastructure_action_audit_events
    ADD CONSTRAINT fk_iaae_execution
        FOREIGN KEY (execution_id)
        REFERENCES infrastructure_action_executions(id)
        ON DELETE CASCADE;

CREATE INDEX idx_iaae_org_execution_created
    ON infrastructure_action_audit_events (organization_id, execution_id, created_at ASC)
    WHERE execution_id IS NOT NULL;

CREATE UNIQUE INDEX uk_iaae_org_dedup_key
    ON infrastructure_action_audit_events (organization_id, dedup_key)
    WHERE dedup_key IS NOT NULL;

ALTER TABLE infrastructure_action_audit_events
    DROP CONSTRAINT chk_iaae_event_type;

ALTER TABLE infrastructure_action_audit_events
    ADD CONSTRAINT chk_iaae_event_type
        CHECK (event_type IN (
            'ACTION_REQUEST_CREATED',
            'ACTION_REQUEST_APPROVED',
            'ACTION_REQUEST_REJECTED',
            'ACTION_REQUEST_CANCELLED',
            'ACTION_REQUEST_EXPIRED',
            'DRY_RUN_VALIDATED',
            'APPROVAL_REQUESTED',
            'APPROVAL_GRANTED',
            'APPROVAL_REJECTED',
            'APPROVAL_EXPIRED',
            'APPROVAL_CANCELLED',
            'EXECUTION_QUEUED',
            'EXECUTION_DISPATCHED',
            'EXECUTION_STARTED',
            'EXECUTION_SUCCEEDED',
            'EXECUTION_FAILED',
            'EXECUTION_TIMED_OUT',
            'EXECUTION_UNKNOWN',
            'EXECUTION_CANCELLED',
            'EXECUTION_RECONCILIATION_COMPLETED',
            'EXECUTION_RECONCILIATION_FAILED',
            'EXECUTION_DISPATCH_RETRY_SCHEDULED',
            'EXECUTION_DISPATCH_TERMINAL_FAILED',
            'EXECUTION_LEASE_RECOVERED'
        ));
