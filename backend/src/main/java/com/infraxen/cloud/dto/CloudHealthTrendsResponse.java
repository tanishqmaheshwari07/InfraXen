package com.infraxen.cloud.dto;

import com.infraxen.cloud.risk.RiskLevel;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

public record CloudHealthTrendsResponse(
        UUID organizationId,
        UUID cloudConnectionId,
        String range,
        OffsetDateTime from,
        OffsetDateTime to,
        int checkpointCount,
        String dataSource,
        boolean riskScoreAvailable,
        String scopeNote,
        List<CloudHealthTrendPoint> points
) {
    public record CloudHealthTrendPoint(
            OffsetDateTime recordedAt,
            UUID syncRunId,
            UUID cloudConnectionId,
            Integer riskScore,
            RiskLevel riskLevel,
            long activeResourcesCount,
            long staleResourcesCount,
            long activeFindingsCount,
            long openFindingsCount,
            long acknowledgedFindingsCount,
            long resolvedFindingsCount,
            long criticalFindingsCount,
            long highFindingsCount,
            long mediumFindingsCount,
            long lowFindingsCount,
            long infoFindingsCount
    ) {
    }
}
