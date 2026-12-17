package com.infraxen.cloud.dto;

import com.infraxen.cloud.actions.InfrastructureActionApprovalStatus;
import com.infraxen.cloud.actions.InfrastructureActionLifecycleStatus;
import com.infraxen.cloud.actions.InfrastructureActionStatus;
import com.infraxen.cloud.actions.InfrastructureActionType;
import com.infraxen.organization.entity.OrganizationRole;

import java.time.OffsetDateTime;
import java.util.Map;
import java.util.UUID;

public record InfrastructureActionRequestResponse(
        UUID requestId,
        UUID organizationId,
        UUID cloudConnectionId,
        UUID targetResourceId,
        String targetExternalResourceId,
        String targetResourceType,
        InfrastructureActionType actionType,
        UUID requestedByUserId,
        InfrastructureActionLifecycleStatus lifecycleStatus,
        InfrastructureActionStatus planStatus,
        boolean dryRun,
        boolean executionSupported,
        boolean approvalRequired,
        InfrastructureActionApprovalStatus approvalStatus,
        OrganizationRole minimumApproverRole,
        OrganizationRole minimumExecutorRole,
        boolean selfApprovalProhibited,
        boolean destructive,
        boolean disruptive,
        boolean securitySensitive,
        Map<String, Object> sanitizedParameters,
        String summary,
        String approvalReason,
        UUID decidedByUserId,
        OffsetDateTime decidedAt,
        String decisionReason,
        OffsetDateTime expiresAt,
        OffsetDateTime createdAt,
        OffsetDateTime updatedAt
) {
}
