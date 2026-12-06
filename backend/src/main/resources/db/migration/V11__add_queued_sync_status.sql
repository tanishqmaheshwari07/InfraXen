ALTER TABLE cloud_connections
    DROP CONSTRAINT chk_cloud_connection_sync_status,
    ADD CONSTRAINT chk_cloud_connection_sync_status
        CHECK (sync_status IN ('NEVER_SYNCED', 'QUEUED', 'IN_PROGRESS', 'SUCCESS', 'FAILED'));

ALTER TABLE cloud_sync_history
    DROP CONSTRAINT chk_cloud_sync_history_status,
    ADD CONSTRAINT chk_cloud_sync_history_status
        CHECK (sync_status IN ('QUEUED', 'IN_PROGRESS', 'SUCCESS', 'FAILED'));
        