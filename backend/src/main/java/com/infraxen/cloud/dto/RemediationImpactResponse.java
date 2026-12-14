package com.infraxen.cloud.dto;

import com.infraxen.cloud.remediation.AnalysisCompleteness;
import com.infraxen.cloud.remediation.ImpactLevel;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public record RemediationImpactResponse(
        UUID findingId,
        String ruleId,
        UUID targetResourceId,
        UUID cloudConnectionId,
        String targetResourceName,
        String targetResourceType,
        String targetExternalResourceId,
        OffsetDateTime analyzedAt,
        int maxTraversalDepth,
        int maxDepthReached,
        int totalPotentiallyAffectedCount,
        List<ImpactedResourceItem> directlyAffectedResources,
        List<ImpactedResourceItem> indirectlyAffectedResources,
        Map<String, Long> affectedCountsByType,
        ImpactLevel impactScope,
        String classificationReason,
        AnalysisCompleteness completeness,
        boolean truncated,
        List<String> warnings,
        boolean executionSupported
) {
    public record ImpactedResourceItem(
            UUID resourceId,
            String externalResourceId,
            String resourceName,
            String resourceType,
            String lifecycleStatus,
            int distance,
            List<RelationshipHop> relationshipPath
    ) {
    }

    public record RelationshipHop(
            UUID fromResourceId,
            UUID toResourceId,
            String relationshipType,
            String direction
    ) {
    }
}
