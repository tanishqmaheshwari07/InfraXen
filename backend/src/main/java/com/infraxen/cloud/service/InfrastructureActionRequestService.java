package com.infraxen.cloud.service;

import com.infraxen.cloud.dto.InfrastructureActionApprovalDecisionRequest;
import com.infraxen.cloud.dto.InfrastructureActionAuditEventResponse;
import com.infraxen.cloud.dto.InfrastructureActionDryRunRequest;
import com.infraxen.cloud.dto.InfrastructureActionRequestResponse;
import com.infraxen.cloud.dto.PagedResponse;

import java.util.UUID;

public interface InfrastructureActionRequestService {

    InfrastructureActionRequestResponse createActionRequest(
            UUID userId,
            UUID organizationId,
            UUID cloudConnectionId,
            InfrastructureActionDryRunRequest request
    );

    PagedResponse<InfrastructureActionRequestResponse> getActionRequests(
            UUID userId,
            UUID organizationId,
            UUID cloudConnectionId,
            String approvalStatus,
            String lifecycleStatus,
            String actionType,
            int page,
            int size,
            String sortBy,
            String direction
    );

    InfrastructureActionRequestResponse getActionRequest(
            UUID userId,
            UUID organizationId,
            UUID cloudConnectionId,
            UUID requestId
    );

    PagedResponse<InfrastructureActionAuditEventResponse> getActionRequestAudit(
            UUID userId,
            UUID organizationId,
            UUID cloudConnectionId,
            UUID requestId,
            int page,
            int size
    );

    InfrastructureActionRequestResponse cancelActionRequest(
            UUID userId,
            UUID organizationId,
            UUID cloudConnectionId,
            UUID requestId
    );

    InfrastructureActionRequestResponse decideActionRequestApproval(
            UUID userId,
            UUID organizationId,
            UUID cloudConnectionId,
            UUID requestId,
            InfrastructureActionApprovalDecisionRequest request
    );
}
