package com.infraxen.cloud.actions;

import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * Trusted, server-constructed command passed to an {@link InfrastructureActionExecutor}.
 * All fields originate from persisted DB state and server-side security checks,
 * never from raw client request parameters.
 */
public record InfrastructureActionExecutionCommand(
        UUID executionId,
        UUID organizationId,
        UUID cloudConnectionId,
        UUID actionRequestId,
        UUID idempotencyKey,
        InfrastructureActionType actionType,
        UUID targetResourceId,
        String targetExternalResourceId,
        String targetResourceType,
        String awsAccountId,
        String awsRegion,
        Map<String, Object> approvedParametersSnapshot,
        InfrastructureActionApprovalPolicy.ServerSideExecutionContext executionContext
) {
    public InfrastructureActionExecutionCommand {
        Objects.requireNonNull(executionId, "executionId is required");
        Objects.requireNonNull(organizationId, "organizationId is required");
        Objects.requireNonNull(cloudConnectionId, "cloudConnectionId is required");
        Objects.requireNonNull(actionRequestId, "actionRequestId is required");
        Objects.requireNonNull(idempotencyKey, "idempotencyKey is required");
        Objects.requireNonNull(actionType, "actionType is required");
        Objects.requireNonNull(targetResourceId, "targetResourceId is required");
        if (targetExternalResourceId == null || targetExternalResourceId.isBlank()) {
            throw new IllegalArgumentException("targetExternalResourceId is required");
        }
        if (targetResourceType == null || targetResourceType.isBlank()) {
            throw new IllegalArgumentException("targetResourceType is required");
        }
        if (awsRegion == null || awsRegion.isBlank()) {
            throw new IllegalArgumentException("awsRegion is required");
        }
        Objects.requireNonNull(executionContext, "executionContext is required");
        approvedParametersSnapshot = approvedParametersSnapshot == null
                ? Map.of()
                : Map.copyOf(approvedParametersSnapshot);
    }
}
