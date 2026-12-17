package com.infraxen.cloud.service;

import com.infraxen.cloud.dto.InfrastructureActionExecutionRequest;
import com.infraxen.cloud.dto.InfrastructureActionExecutionResponse;
import com.infraxen.cloud.dto.PagedResponse;

import java.util.UUID;

/**
 * Orchestrates controlled infrastructure action execution, history queries,
 * and AWS outcome reconciliation for tenant-scoped action requests.
 */
public interface InfrastructureActionExecutionOrchestrationService {

    InfrastructureActionExecutionResponse triggerExecution(
            UUID userId,
            UUID organizationId,
            UUID requestId,
            String idempotencyKey,
            InfrastructureActionExecutionRequest executionRequest
    );

    InfrastructureActionExecutionResponse getExecution(
            UUID userId,
            UUID organizationId,
            UUID executionId
    );

    PagedResponse<InfrastructureActionExecutionResponse> getRequestExecutions(
            UUID userId,
            UUID organizationId,
            UUID requestId,
            int page,
            int size,
            String sortBy,
            String direction
    );

    InfrastructureActionExecutionResponse reconcileExecution(
            UUID userId,
            UUID organizationId,
            UUID executionId
    );
}
