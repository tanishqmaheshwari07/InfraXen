package com.infraxen.cloud.dto;

import com.infraxen.cloud.entity.CloudConnection;

import java.time.OffsetDateTime;
import java.util.UUID;

public record CloudConnectionSyncStatusResponse(
        UUID cloudConnectionId,
        String syncStatus,
        OffsetDateTime lastSyncAttemptAt,
        OffsetDateTime lastSuccessfulSyncAt,
        String syncError
) {

    public static CloudConnectionSyncStatusResponse fromEntity(CloudConnection connection) {
        return new CloudConnectionSyncStatusResponse(
                connection.getId(),
                connection.getSyncStatus(),
                connection.getLastSyncAttemptAt(),
                connection.getLastSuccessfulSyncAt(),
                connection.getSyncError()
        );
    }
}
