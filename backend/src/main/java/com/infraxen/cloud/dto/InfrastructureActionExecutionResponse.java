package com.infraxen.cloud.dto;

import com.infraxen.cloud.actions.InfrastructureActionExecutionStatus;
import com.infraxen.cloud.actions.InfrastructureActionType;

import java.time.OffsetDateTime;
import java.util.Map;
import java.util.UUID;

public record InfrastructureActionExecutionResponse(
        UUID executionId,
        UUID organizationId,
        UUID cloudConnectionId,
        UUID actionRequestId,
        UUID triggeredByUserId,
        String idempotencyKey,
        InfrastructureActionType actionType,
        UUID targetResourceId,
        String targetExternalResourceId,
        String targetResourceType,
        InfrastructureActionExecutionStatus executionStatus,
        int attemptCount,
        String verificationStatus,
        String failureCode,
        String failureMessage,
        Map<String, Object> resultMetadata,
        OffsetDateTime queuedAt,
        OffsetDateTime startedAt,
        OffsetDateTime completedAt,
        OffsetDateTime createdAt,
        OffsetDateTime updatedAt
) {
}
