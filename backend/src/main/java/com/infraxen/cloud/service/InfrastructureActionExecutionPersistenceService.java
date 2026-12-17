package com.infraxen.cloud.service;

import com.infraxen.cloud.actions.InfrastructureActionExecutionResult;
import com.infraxen.cloud.actions.InfrastructureActionExecutionSnapshot;
import com.infraxen.cloud.dto.InfrastructureActionExecutionResponse;
import com.infraxen.cloud.entity.CloudConnection;

import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * Narrow persistence lifecycle service for {@code InfrastructureActionExecution}.
 * Performs no AWS SDK operations and exposes no public execution endpoints.
 */
public interface InfrastructureActionExecutionPersistenceService {

    InfrastructureActionExecutionResponse createQueuedExecution(
            UUID actorUserId,
            InfrastructureActionExecutionSnapshot snapshot,
            CloudConnection connection,
            String idempotencyKey
    );

    InfrastructureActionExecutionResponse claimQueuedExecution(
            UUID organizationId,
            UUID cloudConnectionId,
            UUID executionId,
            String workerId,
            OffsetDateTime leaseExpiresAt
    );

    InfrastructureActionExecutionResponse recordExecutionOutcome(
            UUID organizationId,
            UUID cloudConnectionId,
            UUID executionId,
            InfrastructureActionExecutionResult result
    );

    InfrastructureActionExecutionResponse cancelQueuedExecution(
            UUID actorUserId,
            UUID organizationId,
            UUID cloudConnectionId,
            UUID executionId,
            String reason
    );

    InfrastructureActionExecutionResponse getExecution(
            UUID organizationId,
            UUID cloudConnectionId,
            UUID executionId
    );
}
