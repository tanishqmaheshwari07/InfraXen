package com.infraxen.cloud.dto;

import com.infraxen.cloud.actions.ActionPreconditionStatus;
import com.infraxen.cloud.actions.InfrastructureActionApprovalStatus;
import com.infraxen.cloud.actions.InfrastructureActionStatus;
import com.infraxen.cloud.actions.InfrastructureActionType;
import com.infraxen.cloud.remediation.AnalysisCompleteness;
import com.infraxen.cloud.remediation.ImpactLevel;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public record InfrastructureActionPlanResponse(
        UUID planId,
        UUID organizationId,
        UUID cloudConnectionId,
        UUID targetResourceId,
        String targetExternalResourceId,
        String targetResourceName,
        String targetResourceType,
        InfrastructureActionType actionType,
        InfrastructureActionStatus status,
        boolean dryRun,
        boolean executionSupported,
        boolean requiresApproval,
        String requiredApprovalRole,
        boolean approvalRequired,
        InfrastructureActionApprovalStatus approvalStatus,
        String approvalReason,
        boolean destructive,
        boolean disruptive,
        boolean securitySensitive,
        String summary,
        String noChangesNotice,
        List<ActionPrecondition> preconditions,
        List<String> proposedChanges,
        List<ActionRisk> risks,
        List<String> warnings,
        List<String> validationErrors,
        ActionImpactContext impact,
        OffsetDateTime generatedAt
) {
    public record ActionPrecondition(
            String code,
            String description,
            ActionPreconditionStatus status,
            boolean satisfied,
            boolean blocksExecution,
            String detail,
            Map<String, Object> evidence
    ) {
    }

    public record ActionRisk(
            String severity,
            String category,
            String description
    ) {
    }

    public record ActionImpactContext(
            boolean impactAnalysisAvailable,
            boolean impactAnalysisComplete,
            ImpactLevel impactLevel,
            AnalysisCompleteness completeness,
            int affectedResourceCount,
            int maxTraversalDepth,
            boolean truncated,
            List<ActionImpactedResource> affectedResources,
            List<String> warnings,
            List<String> analysisLimitations
    ) {
    }

    public record ActionImpactedResource(
            UUID resourceId,
            String resourceType,
            String resourceName,
            String externalResourceId,
            String lifecycleStatus,
            int distance,
            List<String> relationshipTypes
    ) {
    }
}
