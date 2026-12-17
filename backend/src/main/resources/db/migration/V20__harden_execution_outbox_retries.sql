ALTER TABLE infrastructure_action_executions
    ADD COLUMN dispatch_attempt_count INTEGER NOT NULL DEFAULT 0,
    ADD COLUMN next_dispatch_attempt_at TIMESTAMPTZ;

ALTER TABLE infrastructure_action_executions
    ADD CONSTRAINT chk_iae_dispatch_attempt_count
        CHECK (dispatch_attempt_count >= 0);

ALTER TABLE infrastructure_action_executions
    DROP CONSTRAINT chk_iae_dispatch_status;

ALTER TABLE infrastructure_action_executions
    ADD CONSTRAINT chk_iae_dispatch_status
        CHECK (dispatch_status IN ('PENDING', 'PUBLISHED', 'FAILED', 'TERMINAL_FAILED'));

CREATE INDEX idx_iae_outbox_recoverable
    ON infrastructure_action_executions (dispatch_status, next_dispatch_attempt_at, created_at)
    WHERE execution_status = 'QUEUED' AND dispatch_status IN ('PENDING', 'FAILED');
