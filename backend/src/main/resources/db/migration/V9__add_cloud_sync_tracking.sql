ALTER TABLE cloud_connections
ADD COLUMN last_sync_attempt_at TIMESTAMPTZ,
ADD COLUMN last_successful_sync_at TIMESTAMPTZ,
ADD COLUMN sync_status VARCHAR(30) NOT NULL DEFAULT 'NEVER_SYNCED',
ADD COLUMN sync_error VARCHAR(500);

ALTER TABLE cloud_connections
ADD CONSTRAINT chk_cloud_connection_sync_status
CHECK (sync_status IN ('NEVER_SYNCED', 'IN_PROGRESS', 'SUCCESS', 'FAILED'));