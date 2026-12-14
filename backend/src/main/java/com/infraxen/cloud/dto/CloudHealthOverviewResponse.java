package com.infraxen.cloud.dto;

import com.infraxen.cloud.risk.RiskLevel;

import java.time.OffsetDateTime;
import java.util.UUID;

public record CloudHealthOverviewResponse(
        UUID organizationId,
        UUID cloudConnectionId,
        int riskScore,
        RiskLevel riskLevel,
        OffsetDateTime evaluatedAt,
        long activeResourcesCount,
        long staleResourcesCount,
        long deletedResourcesCount,
        long activeFindingsCount,
        long openFindingsCount,
        long acknowledgedFindingsCount,
        long resolvedFindingsCount,
        long criticalFindingsCount,
        long highFindingsCount,
        int connectionCount,
        int staleConnectionCount,
        String syncStatus,
        OffsetDateTime lastSuccessfulSyncAt,
        OffsetDateTime lastSyncAttemptAt,
        boolean inventoryStale
) {
}
