package com.infraxen.cloud.dto;

import com.infraxen.cloud.entity.CloudFindingSeverity;
import com.infraxen.cloud.entity.CloudFindingStatus;
import com.infraxen.cloud.risk.RiskLevel;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public record CloudRiskScoreResponse(
        UUID organizationId,
        UUID cloudConnectionId,
        int score,
        RiskLevel riskLevel,
        OffsetDateTime evaluatedAt,
        double rawWeightedPoints,
        double totalWeightedPoints,
        long activeFindingCount,
        long openFindingCount,
        long acknowledgedFindingCount,
        long resolvedFindingCount,
        Map<String, RiskSeverityBreakdown> breakdownBySeverity,
        Map<String, RiskCategoryBreakdown> breakdownByFindingType,
        List<RiskDriverItem> topRiskDrivers,
        List<ConnectionRiskSummary> connectionBreakdown
) {
    public record RiskSeverityBreakdown(
            long openCount,
            long acknowledgedCount,
            double rawPoints,
            double effectivePoints
    ) {
    }

    public record RiskCategoryBreakdown(
            long count,
            double effectivePoints
    ) {
    }

    public record RiskDriverItem(
            UUID findingId,
            UUID cloudConnectionId,
            UUID resourceId,
            String ruleId,
            String findingType,
            CloudFindingSeverity severity,
            CloudFindingStatus status,
            String title,
            double effectivePoints
    ) {
    }

    public record ConnectionRiskSummary(
            UUID cloudConnectionId,
            String connectionName,
            int score,
            RiskLevel riskLevel,
            long activeFindingCount
    ) {
    }
}
