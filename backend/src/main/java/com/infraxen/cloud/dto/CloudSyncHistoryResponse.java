package com.infraxen.cloud.dto;

import com.infraxen.cloud.entity.CloudSyncHistory;

import java.time.OffsetDateTime;
import java.util.UUID;

public record CloudSyncHistoryResponse(
        UUID syncRunId,
        UUID cloudConnectionId,
        UUID organizationId,
        UUID initiatedByUserId,
        OffsetDateTime startedAt,
        OffsetDateTime completedAt,
        String syncStatus,
        int discoveredCount,
        int createdCount,
        int updatedCount,
        int staleCount,
        String errorSummary
) {

    public static CloudSyncHistoryResponse fromEntity(CloudSyncHistory history) {
        return new CloudSyncHistoryResponse(
                history.getId(),
                history.getCloudConnectionId(),
                history.getOrganizationId(),
                history.getInitiatedByUserId(),
                history.getStartedAt(),
                history.getCompletedAt(),
                history.getSyncStatus(),
                history.getDiscoveredCount(),
                history.getCreatedCount(),
                history.getUpdatedCount(),
                history.getStaleCount(),
                history.getErrorSummary()
        );
    }
}
