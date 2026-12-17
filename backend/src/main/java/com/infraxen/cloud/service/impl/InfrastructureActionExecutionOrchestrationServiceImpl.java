package com.infraxen.cloud.service.impl;

import com.infraxen.cloud.actions.InfrastructureActionParameterSanitizer;
import com.infraxen.cloud.actions.ExecutionRevalidationResult;
import com.infraxen.cloud.actions.InfrastructureActionApprovalDecision;
import com.infraxen.cloud.actions.InfrastructureActionApprovalPolicy;
import com.infraxen.cloud.actions.InfrastructureActionApprovalStatus;
import com.infraxen.cloud.actions.InfrastructureActionDescriptor;
import com.infraxen.cloud.actions.InfrastructureActionExecutionEligibility;
import com.infraxen.cloud.actions.InfrastructureActionExecutionProperties;
import com.infraxen.cloud.actions.InfrastructureActionExecutionSnapshot;
import com.infraxen.cloud.actions.InfrastructureActionExecutionStatus;
import com.infraxen.cloud.actions.InfrastructureActionFreshnessRevalidator;
import com.infraxen.cloud.actions.InfrastructureActionLifecycleStatus;
import com.infraxen.cloud.actions.InfrastructureActionRegistry;
import com.infraxen.cloud.actions.InfrastructureActionStatus;
import com.infraxen.cloud.dto.InfrastructureActionExecutionRequest;
import com.infraxen.cloud.dto.InfrastructureActionExecutionResponse;
import com.infraxen.cloud.dto.PagedResponse;
import com.infraxen.cloud.entity.CloudConnection;
import com.infraxen.cloud.entity.CloudResource;
import com.infraxen.cloud.entity.CloudResourceRelationship;
import com.infraxen.cloud.entity.InfrastructureActionExecution;
import com.infraxen.cloud.entity.InfrastructureActionRequest;
import com.infraxen.cloud.messaging.ActionExecutionDispatchService;
import com.infraxen.cloud.repository.CloudConnectionRepository;
import com.infraxen.cloud.repository.CloudResourceRelationshipRepository;
import com.infraxen.cloud.repository.CloudResourceRepository;
import com.infraxen.cloud.repository.InfrastructureActionExecutionRepository;
import com.infraxen.cloud.repository.InfrastructureActionRequestRepository;
import com.infraxen.cloud.service.InfrastructureActionExecutionOrchestrationService;
import com.infraxen.cloud.service.InfrastructureActionExecutionPersistenceService;
import com.infraxen.common.exception.ResourceNotFoundException;
import com.infraxen.organization.entity.OrganizationRole;
import com.infraxen.organization.security.OrganizationContext;
import com.infraxen.organization.service.OrganizationAuthorizationService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

@Service
@RequiredArgsConstructor
@Slf4j
public class InfrastructureActionExecutionOrchestrationServiceImpl
        implements InfrastructureActionExecutionOrchestrationService {

    private static final int MAX_IDEMPOTENCY_KEY_LENGTH = 128;
    private static final int MAX_PAGE_SIZE = 100;
    private static final Set<String> ALLOWED_SORT_FIELDS = Set.of(
            "createdAt",
            "updatedAt",
            "queuedAt",
            "startedAt",
            "completedAt",
            "executionStatus",
            "actionType"
    );

    private final OrganizationAuthorizationService organizationAuthorizationService;
    private final InfrastructureActionRequestRepository actionRequestRepository;
    private final InfrastructureActionExecutionRepository executionRepository;
    private final CloudConnectionRepository cloudConnectionRepository;
    private final CloudResourceRepository cloudResourceRepository;
    private final CloudResourceRelationshipRepository cloudResourceRelationshipRepository;
    private final InfrastructureActionRegistry actionRegistry;
    private final InfrastructureActionApprovalPolicy approvalPolicy;
    private final InfrastructureActionExecutionProperties executionProperties;
    private final InfrastructureActionParameterSanitizer parameterSanitizer;
    private final InfrastructureActionFreshnessRevalidator freshnessRevalidator;
    private final InfrastructureActionExecutionPersistenceService persistenceService;
    private final ActionExecutionDispatchService dispatchService;
    private final ActionExecutionReconciliationService reconciliationService;
    private final TransactionTemplate transactionTemplate;

    @Override
    public InfrastructureActionExecutionResponse triggerExecution(
            UUID userId,
            UUID organizationId,
            UUID requestId,
            String idempotencyKey,
            InfrastructureActionExecutionRequest executionRequest) {

        requireUserId(userId);
        if (organizationId == null || requestId == null || executionRequest == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Execution request parameters are required");
        }

        String trimmedIdempotencyKey = normalizeIdempotencyKey(idempotencyKey);
        if (!executionRequest.confirmExecution()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Explicit execution confirmation is required");
        }
        String expectedExternalId = executionRequest.expectedTargetExternalResourceId() == null
                ? ""
                : executionRequest.expectedTargetExternalResourceId().trim();
        if (expectedExternalId.isEmpty()) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "expectedTargetExternalResourceId is required"
            );
        }

        OrganizationContext actorContext = organizationAuthorizationService.requireRole(
                userId,
                organizationId,
                OrganizationRole.ADMIN
        );

        // TX 1: validate, lock request, revalidate eligibility/freshness, and persist QUEUED execution.
        // Outer method intentionally avoids @Transactional so TX 1 commits before RabbitMQ dispatch.
        InfrastructureActionExecutionResponse queued = transactionTemplate.execute(status -> {
            OffsetDateTime now = OffsetDateTime.now();

            InfrastructureActionRequest actionRequest = actionRequestRepository
                    .findByIdAndOrganizationIdForUpdate(requestId, organizationId)
                    .orElseThrow(() -> new ResourceNotFoundException("Infrastructure action request not found"));

            if (!executionProperties.isExecutionEnabled()) {
                throw new ResponseStatusException(
                        HttpStatus.CONFLICT,
                        "Infrastructure action execution is disabled by configuration"
                );
            }
            if (!executionProperties.isActionExecutionEnabled(actionRequest.getActionType())) {
                throw new ResponseStatusException(
                        HttpStatus.CONFLICT,
                        "Action type is not permitted by execution allowlist"
                );
            }

            validateRequestStateForExecution(actionRequest, now);

            InfrastructureActionDescriptor descriptor = actionRegistry
                    .findDescriptor(actionRequest.getActionType().name())
                    .orElseThrow(() -> new ResponseStatusException(
                            HttpStatus.CONFLICT,
                            "Action type is not registered for execution"
                    ));

            OrganizationRole effectiveMinExecutorRole = resolveEffectiveMinExecutorRole(actionRequest, descriptor);
            if (!actorContext.role().hasAtLeast(effectiveMinExecutorRole)) {
                throw new ResponseStatusException(
                        HttpStatus.FORBIDDEN,
                        "Insufficient organization role to execute this action"
                );
            }

            if (!Objects.equals(expectedExternalId, actionRequest.getTargetExternalResourceId())) {
                throw new ResponseStatusException(
                        HttpStatus.CONFLICT,
                        "Target external resource ID does not match the approved action request"
                );
            }

            CloudConnection connection = cloudConnectionRepository
                    .findByIdAndOrganizationId(actionRequest.getCloudConnectionId(), organizationId)
                    .orElseThrow(() -> new ResourceNotFoundException("Cloud connection not found"));

            CloudResource targetResource = actionRequest.getTargetResourceId() == null
                    ? null
                    : cloudResourceRepository
                            .findByIdAndCloudConnectionId(actionRequest.getTargetResourceId(), connection.getId())
                            .orElse(null);

            List<CloudResource> connectionResources = cloudResourceRepository
                    .findAllByCloudConnectionId(connection.getId());
            if (connectionResources == null) {
                connectionResources = List.of();
            }

            List<CloudResourceRelationship> connectionRelationships = cloudResourceRelationshipRepository
                    .findAllByOrganizationIdAndCloudConnectionId(organizationId, connection.getId());
            if (connectionRelationships == null) {
                connectionRelationships = List.of();
            }

            OrganizationRole currentDeciderRole = resolveCurrentDeciderRole(
                    actionRequest.getDecidedByUserId(),
                    organizationId
            );

            InfrastructureActionExecutionSnapshot snapshot = InfrastructureActionExecutionSnapshot.fromPersistedRequest(
                    actionRequest,
                    descriptor,
                    parameterSanitizer,
                    connection,
                    now
            );

            InfrastructureActionApprovalDecision decision = actionRequest.isApprovalRequired()
                    ? new InfrastructureActionApprovalDecision(
                            actionRequest.getApprovalStatus(),
                            actionRequest.getDecidedByUserId(),
                            currentDeciderRole,
                            actionRequest.getDecisionReason(),
                            actionRequest.getDecidedAt(),
                            actionRequest.getExpiresAt()
                    )
                    : null;

            InfrastructureActionApprovalPolicy.ServerSideExecutionContext approvalContext =
                    new InfrastructureActionApprovalPolicy.ServerSideExecutionContext(
                            true,
                            true,
                            userId,
                            actorContext.role(),
                            true,
                            descriptor,
                            actionRequest.getPlanStatus(),
                            actionRequest.getRequestedByUserId(),
                            decision,
                            executionProperties.isActionExecutionEnabled(actionRequest.getActionType()),
                            now
                    );

            InfrastructureActionExecutionEligibility eligibility = new InfrastructureActionExecutionEligibility(
                    approvalContext,
                    actionRequest.getLifecycleStatus(),
                    "ACTIVE".equalsIgnoreCase(connection.getStatus()),
                    "AWS".equalsIgnoreCase(connection.getProvider()),
                    Objects.equals(expectedExternalId, actionRequest.getTargetExternalResourceId()),
                    executionProperties.isExecutionEnabled(),
                    executionProperties.isActionExecutionEnabled(actionRequest.getActionType())
            );
            if (!eligibility.isEligible(approvalPolicy)) {
                throw new ResponseStatusException(
                        HttpStatus.CONFLICT,
                        "Action request is not eligible for execution"
                );
            }

            ExecutionRevalidationResult revalidation = freshnessRevalidator.revalidate(
                    snapshot,
                    actionRequest,
                    connection,
                    targetResource,
                    connectionResources,
                    connectionRelationships,
                    userId,
                    actorContext.role(),
                    currentDeciderRole,
                    true,
                    true,
                    now
            );
            if (!revalidation.eligible()) {
                String message = revalidation.failureReasons().isEmpty()
                        ? "Execution freshness revalidation failed: " + revalidation.status()
                        : String.join("; ", revalidation.failureReasons());
                throw new ResponseStatusException(HttpStatus.CONFLICT, message);
            }

            return persistenceService.createQueuedExecution(
                    userId,
                    snapshot,
                    connection,
                    trimmedIdempotencyKey
            );
        });

        if (queued == null) {
            throw new IllegalStateException("Execution persistence returned null");
        }

        if (queued.executionStatus() == InfrastructureActionExecutionStatus.QUEUED) {
            try {
                dispatchService.dispatchPendingExecution(
                        organizationId,
                        queued.cloudConnectionId(),
                        queued.executionId()
                );
            } catch (RuntimeException ex) {
                log.warn(
                        "Immediate execution dispatch failed; queued execution preserved for outbox recovery executionId={} organizationId={} error={}",
                        queued.executionId(),
                        organizationId,
                        ex.getClass().getSimpleName()
                );
            }
        }

        return persistenceService.getExecution(
                organizationId,
                queued.cloudConnectionId(),
                queued.executionId()
        );
    }

    @Override
    @Transactional(readOnly = true)
    public InfrastructureActionExecutionResponse getExecution(
            UUID userId,
            UUID organizationId,
            UUID executionId) {

        requireUserId(userId);
        organizationAuthorizationService.requireMembership(userId, organizationId);

        InfrastructureActionExecution execution = executionRepository
                .findByIdAndOrganizationId(executionId, organizationId)
                .orElseThrow(() -> new ResourceNotFoundException("Infrastructure action execution not found"));

        return toResponse(execution);
    }

    @Override
    @Transactional(readOnly = true)
    public PagedResponse<InfrastructureActionExecutionResponse> getRequestExecutions(
            UUID userId,
            UUID organizationId,
            UUID requestId,
            int page,
            int size,
            String sortBy,
            String direction) {

        requireUserId(userId);
        organizationAuthorizationService.requireMembership(userId, organizationId);

        actionRequestRepository.findByIdAndOrganizationId(requestId, organizationId)
                .orElseThrow(() -> new ResourceNotFoundException("Infrastructure action request not found"));

        int safePage = Math.max(page, 0);
        int safeSize = Math.min(Math.max(size, 1), MAX_PAGE_SIZE);
        String validatedSortBy = validateSortBy(sortBy);
        Sort.Direction sortDirection = "asc".equalsIgnoreCase(direction)
                ? Sort.Direction.ASC
                : Sort.Direction.DESC;

        Page<InfrastructureActionExecution> executions = executionRepository
                .findAllByOrganizationIdAndActionRequestId(
                        organizationId,
                        requestId,
                        PageRequest.of(safePage, safeSize, Sort.by(sortDirection, validatedSortBy))
                );

        return PagedResponse.fromPage(executions, this::toResponse);
    }

    @Override
    public InfrastructureActionExecutionResponse reconcileExecution(
            UUID userId,
            UUID organizationId,
            UUID executionId) {

        requireUserId(userId);
        organizationAuthorizationService.requireRole(userId, organizationId, OrganizationRole.ADMIN);

        InfrastructureActionExecution execution = executionRepository
                .findByIdAndOrganizationId(executionId, organizationId)
                .orElseThrow(() -> new ResourceNotFoundException("Infrastructure action execution not found"));

        if (execution.getExecutionStatus() != InfrastructureActionExecutionStatus.UNKNOWN) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "Only UNKNOWN executions can be reconciled"
            );
        }

        return reconciliationService.reconcileUnknownExecutionWithAwsVerification(
                userId,
                organizationId,
                execution.getCloudConnectionId(),
                executionId
        );
    }

    private void validateRequestStateForExecution(
            InfrastructureActionRequest actionRequest,
            OffsetDateTime now) {

        if (actionRequest.getLifecycleStatus() != InfrastructureActionLifecycleStatus.PLANNED) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "Action request is not in PLANNED lifecycle state"
            );
        }
        if (actionRequest.getExpiresAt() != null && !actionRequest.getExpiresAt().isAfter(now)) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "Action request has expired"
            );
        }
        if (actionRequest.getPlanStatus() != InfrastructureActionStatus.VALIDATED_DRY_RUN) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "Action request plan status is not VALIDATED_DRY_RUN"
            );
        }
        if (actionRequest.isApprovalRequired()) {
            if (actionRequest.getApprovalStatus() != InfrastructureActionApprovalStatus.APPROVED) {
                throw new ResponseStatusException(
                        HttpStatus.CONFLICT,
                        "Action request must be APPROVED before execution"
                );
            }
            if (actionRequest.getDecidedByUserId() == null) {
                throw new ResponseStatusException(
                        HttpStatus.CONFLICT,
                        "Approved action request is missing decider identity"
                );
            }
            if (actionRequest.isSelfApprovalProhibited()
                    && !approvalPolicy.isApproverDistinctFromRequester(
                            actionRequest.getRequestedByUserId(),
                            actionRequest.getDecidedByUserId())) {
                throw new ResponseStatusException(
                        HttpStatus.CONFLICT,
                        "Requester and approver must be distinct users"
                );
            }
        }
    }

    private OrganizationRole resolveEffectiveMinExecutorRole(
            InfrastructureActionRequest actionRequest,
            InfrastructureActionDescriptor descriptor) {

        OrganizationRole policyRole = approvalPolicy.evaluate(descriptor).minimumExecutorRole();
        OrganizationRole persistedRole = actionRequest.getMinimumExecutorRole();
        if (persistedRole != null && persistedRole.hasAtLeast(policyRole)) {
            return persistedRole;
        }
        return policyRole;
    }

    private OrganizationRole resolveCurrentDeciderRole(UUID deciderUserId, UUID organizationId) {
        if (deciderUserId == null) {
            return null;
        }
        try {
            return organizationAuthorizationService
                    .requireMembership(deciderUserId, organizationId)
                    .role();
        } catch (ResponseStatusException ex) {
            return null;
        }
    }

    private String normalizeIdempotencyKey(String idempotencyKey) {
        if (idempotencyKey == null || idempotencyKey.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Idempotency-Key header is required");
        }
        String trimmed = idempotencyKey.trim();
        if (trimmed.length() > MAX_IDEMPOTENCY_KEY_LENGTH) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Idempotency-Key must not exceed " + MAX_IDEMPOTENCY_KEY_LENGTH + " characters"
            );
        }
        return trimmed;
    }

    private String validateSortBy(String sortBy) {
        if (sortBy == null || sortBy.isBlank()) {
            return "createdAt";
        }
        String trimmed = sortBy.trim();
        if (!ALLOWED_SORT_FIELDS.contains(trimmed)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Unsupported sort field: " + trimmed);
        }
        return trimmed;
    }

    private void requireUserId(UUID userId) {
        if (userId == null) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Authentication is required");
        }
    }

    private InfrastructureActionExecutionResponse toResponse(InfrastructureActionExecution execution) {
        return new InfrastructureActionExecutionResponse(
                execution.getId(),
                execution.getOrganizationId(),
                execution.getCloudConnectionId(),
                execution.getActionRequestId(),
                execution.getTriggeredByUserId(),
                execution.getIdempotencyKey(),
                execution.getActionType(),
                execution.getTargetResourceId(),
                execution.getTargetExternalResourceId(),
                execution.getTargetResourceType(),
                execution.getExecutionStatus(),
                execution.getAttemptCount(),
                execution.getVerificationStatus(),
                execution.getFailureCode(),
                execution.getFailureMessage(),
                execution.getResultMetadata() != null ? execution.getResultMetadata() : Map.of(),
                execution.getQueuedAt(),
                execution.getStartedAt(),
                execution.getCompletedAt(),
                execution.getCreatedAt(),
                execution.getUpdatedAt()
        );
    }
}
