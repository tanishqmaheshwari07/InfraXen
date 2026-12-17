ALTER TABLE infrastructure_action_requests
    ADD COLUMN decided_by_user_id UUID,
    ADD COLUMN decided_at TIMESTAMPTZ,
    ADD COLUMN decision_reason VARCHAR(500);

ALTER TABLE infrastructure_action_requests
    ADD CONSTRAINT fk_iar_decided_by_user
        FOREIGN KEY (decided_by_user_id)
        REFERENCES users(id)
        ON DELETE SET NULL;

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
            'APPROVAL_CANCELLED'
        ));
