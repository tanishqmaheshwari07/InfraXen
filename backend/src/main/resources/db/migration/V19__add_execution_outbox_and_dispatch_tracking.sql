ALTER TABLE infrastructure_action_executions
    ADD COLUMN dispatch_status VARCHAR(30) NOT NULL DEFAULT 'PENDING',
    ADD COLUMN dispatched_at TIMESTAMPTZ,
    ADD COLUMN executor_dispatched_at TIMESTAMPTZ,
    ADD COLUMN last_dispatch_error VARCHAR(500);

ALTER TABLE infrastructure_action_executions
    ADD CONSTRAINT chk_iae_dispatch_status
        CHECK (dispatch_status IN ('PENDING', 'PUBLISHED', 'FAILED'));

CREATE INDEX idx_iae_outbox_pending
    ON infrastructure_action_executions (dispatch_status, created_at)
    WHERE execution_status = 'QUEUED' AND dispatch_status = 'PENDING';

CREATE INDEX idx_iae_running_lease_expiry
    ON infrastructure_action_executions (lease_expires_at)
    WHERE execution_status = 'RUNNING' AND lease_expires_at IS NOT NULL;
