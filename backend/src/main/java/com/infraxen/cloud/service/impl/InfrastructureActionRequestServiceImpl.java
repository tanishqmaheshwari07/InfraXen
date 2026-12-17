package com.infraxen.cloud.service.impl;

import com.infraxen.cloud.actions.InfrastructureActionApprovalPolicy;
import com.infraxen.cloud.actions.InfrastructureActionApprovalRequirement;
import com.infraxen.cloud.actions.InfrastructureActionApprovalStatus;
import com.infraxen.cloud.actions.InfrastructureActionAuditEventType;
import com.infraxen.cloud.actions.InfrastructureActionDescriptor;
import com.infraxen.cloud.actions.InfrastructureActionDryRunEngine;
import com.infraxen.cloud.actions.InfrastructureActionExecutionStatus;
import com.infraxen.cloud.actions.InfrastructureActionLifecycleStatus;
import com.infraxen.cloud.actions.InfrastructureActionParameterSanitizer;
import com.infraxen.cloud.actions.InfrastructureActionRegistry;
import com.infraxen.cloud.actions.InfrastructureActionStatus;
import com.infraxen.cloud.actions.InfrastructureActionType;
import com.infraxen.cloud.dto.InfrastructureActionApprovalDecisionRequest;
import com.infraxen.cloud.dto.InfrastructureActionAuditEventResponse;
import com.infraxen.cloud.dto.InfrastructureActionDryRunRequest;
import com.infraxen.cloud.dto.InfrastructureActionPlanResponse;
import com.infraxen.cloud.dto.InfrastructureActionRequestResponse;
import com.infraxen.cloud.dto.PagedResponse;
import com.infraxen.cloud.entity.CloudConnection;
import com.infraxen.cloud.entity.CloudResource;
import com.infraxen.cloud.entity.CloudResourceRelationship;
import com.infraxen.cloud.entity.InfrastructureActionAuditEvent;
import com.infraxen.cloud.entity.InfrastructureActionExecution;
import com.infraxen.cloud.entity.InfrastructureActionRequest;
import com.infraxen.cloud.repository.CloudConnectionRepository;
import com.infraxen.cloud.repository.CloudResourceRelationshipRepository;
import com.infraxen.cloud.repository.CloudResourceRepository;
import com.infraxen.cloud.repository.InfrastructureActionAuditEventRepository;
import com.infraxen.cloud.repository.InfrastructureActionExecutionRepository;
import com.infraxen.cloud.repository.InfrastructureActionRequestRepository;
import com.infraxen.cloud.service.InfrastructureActionExecutionPersistenceService;
import com.infraxen.cloud.service.InfrastructureActionRequestService;
import com.infraxen.common.exception.ResourceNotFoundException;
import com.infraxen.organization.entity.OrganizationRole;
import com.infraxen.organization.security.OrganizationContext;
import com.infraxen.organization.service.OrganizationAuthorizationService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.OffsetDateTime;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

@Service
public class InfrastructureActionRequestServiceImpl implements InfrastructureActionRequestService {

    private static final Logger log = LoggerFactory.getLogger(InfrastructureActionRequestServiceImpl.class);
    private static final int MAX_AUDIT_PAGE_SIZE = 100;
    private static final int MAX_REQUESTS_PAGE_SIZE = 100;
    private static final Set<String> ALLOWED_REQUEST_SORT_FIELDS = Set.of(
            "createdAt",
            "updatedAt",
            "expiresAt",
            "decidedAt",
            "approvalStatus",
            "lifecycleStatus",
            "actionType"
    );

    private final OrganizationAuthorizationService authorizationService;
    private final CloudConnectionRepository cloudConnectionRepository;
    private final CloudResourceRepository cloudResourceRepository;
    private final CloudResourceRelationshipRepository cloudResourceRelationshipRepository;
    private final InfrastructureActionRegistry actionRegistry;
    private final InfrastructureActionDryRunEngine dryRunEngine;
    private final InfrastructureActionApprovalPolicy approvalPolicy;
    private final InfrastructureActionParameterSanitizer parameterSanitizer;
    private final InfrastructureActionRequestRepository actionRequestRepository;
    private final InfrastructureActionAuditEventRepository auditEventRepository;
    private final InfrastructureActionExecutionRepository executionRepository;
    private final InfrastructureActionExecutionPersistenceService executionPersistenceService;

    public InfrastructureActionRequestServiceImpl(
            OrganizationAuthorizationService authorizationService,
            CloudConnectionRepository cloudConnectionRepository,
            CloudResourceRepository cloudResourceRepository,
            CloudResourceRelationshipRepository cloudResourceRelationshipRepository,
            InfrastructureActionRegistry actionRegistry,
            InfrastructureActionDryRunEngine dryRunEngine,
            InfrastructureActionApprovalPolicy approvalPolicy,
            InfrastructureActionParameterSanitizer parameterSanitizer,
            InfrastructureActionRequestRepository actionRequestRepository,
            InfrastructureActionAuditEventRepository auditEventRepository) {
        this(
                authorizationService,
                cloudConnectionRepository,
                cloudResourceRepository,
                cloudResourceRelationshipRepository,
                actionRegistry,
                dryRunEngine,
                approvalPolicy,
                parameterSanitizer,
                actionRequestRepository,
                auditEventRepository,
                null,
                null
        );
    }

    @Autowired
    public InfrastructureActionRequestServiceImpl(
            OrganizationAuthorizationService authorizationService,
            CloudConnectionRepository cloudConnectionRepository,
            CloudResourceRepository cloudResourceRepository,
            CloudResourceRelationshipRepository cloudResourceRelationshipRepository,
            InfrastructureActionRegistry actionRegistry,
            InfrastructureActionDryRunEngine dryRunEngine,
            InfrastructureActionApprovalPolicy approvalPolicy,
            InfrastructureActionParameterSanitizer parameterSanitizer,
            InfrastructureActionRequestRepository actionRequestRepository,
            InfrastructureActionAuditEventRepository auditEventRepository,
            InfrastructureActionExecutionRepository executionRepository,
            InfrastructureActionExecutionPersistenceService executionPersistenceService) {
        this.authorizationService = authorizationService;
        this.cloudConnectionRepository = cloudConnectionRepository;
        this.cloudResourceRepository = cloudResourceRepository;
        this.cloudResourceRelationshipRepository = cloudResourceRelationshipRepository;
        this.actionRegistry = actionRegistry;
        this.dryRunEngine = dryRunEngine;
        this.approvalPolicy = approvalPolicy;
        this.parameterSanitizer = parameterSanitizer;
        this.actionRequestRepository = actionRequestRepository;
        this.auditEventRepository = auditEventRepository;
        this.executionRepository = executionRepository;
        this.executionPersistenceService = executionPersistenceService;
    }

    @Override
    @Transactional
    public InfrastructureActionRequestResponse createActionRequest(
            UUID userId,
            UUID organizationId,
            UUID cloudConnectionId,
            InfrastructureActionDryRunRequest request) {

        authorizationService.requireRole(userId, organizationId, OrganizationRole.ADMIN);

        if (request == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Action request body is required");
        }

        InfrastructureActionDescriptor descriptor = actionRegistry
                .findDescriptor(request.actionType())
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.BAD_REQUEST,
                        "Unsupported infrastructure action type: " + request.actionType()
                ));

        CloudConnection connection = cloudConnectionRepository
                .findByIdAndOrganizationId(cloudConnectionId, organizationId)
                .orElseThrow(() -> new ResourceNotFoundException("Cloud connection not found"));

        CloudResource targetResource = cloudResourceRepository
                .findByIdAndCloudConnectionId(request.targetResourceId(), cloudConnectionId)
                .orElseThrow(() -> new ResourceNotFoundException("Cloud resource not found in connection"));

        List<CloudResource> connectionResources = cloudResourceRepository
                .findAllByCloudConnectionId(cloudConnectionId);
        if (connectionResources == null) {
            connectionResources = List.of();
        }
        List<CloudResourceRelationship> connectionRelationships = List.of();
        if (cloudResourceRelationshipRepository != null) {
            List<CloudResourceRelationship> loaded = cloudResourceRelationshipRepository
                    .findAllByOrganizationIdAndCloudConnectionId(organizationId, cloudConnectionId);
            if (loaded != null) {
                connectionRelationships = loaded;
            }
        }

        OffsetDateTime now = OffsetDateTime.now();
        InfrastructureActionPlanResponse dryRunPlan = dryRunEngine.buildDryRunPlan(
                organizationId,
                connection,
                targetResource,
                descriptor,
                request,
                connectionResources,
                connectionRelationships,
                now
        );

        if (dryRunPlan.status() == InfrastructureActionStatus.INVALID_REQUEST) {
            String message = dryRunPlan.validationErrors().isEmpty()
                    ? "Action request failed dry-run validation"
                    : String.join("; ", dryRunPlan.validationErrors());
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
        }
        if (dryRunPlan.status() != InfrastructureActionStatus.VALIDATED_DRY_RUN) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "Action request cannot be planned because preconditions failed"
            );
        }

        InfrastructureActionApprovalRequirement approvalReq = approvalPolicy.evaluate(descriptor);
        Map<String, Object> sanitizedParams = parameterSanitizer.sanitizeActionParameters(
                descriptor,
                request.parameters()
        );

        InfrastructureActionRequest entity = new InfrastructureActionRequest();
        entity.setOrganizationId(organizationId);
        entity.setCloudConnectionId(cloudConnectionId);
        entity.setTargetResourceId(targetResource.getId());
        entity.setTargetExternalResourceId(targetResource.getExternalResourceId());
        entity.setTargetResourceType(dryRunPlan.targetResourceType());
        entity.setActionType(descriptor.actionType());
        entity.setRequestedByUserId(userId);
        entity.setPlanStatus(dryRunPlan.status());
        entity.setLifecycleStatus(InfrastructureActionLifecycleStatus.PLANNED);
        entity.setDryRun(true);
        entity.setExecutionSupported(false);
        entity.setApprovalRequired(approvalReq.approvalRequired());
        entity.setApprovalStatus(approvalReq.approvalStatus());
        entity.setMinimumApproverRole(approvalReq.minimumApproverRole());
        entity.setMinimumExecutorRole(approvalReq.minimumExecutorRole());
        entity.setSelfApprovalProhibited(approvalReq.selfApprovalProhibited());
        entity.setDestructive(descriptor.destructive());
        entity.setDisruptive(descriptor.disruptive());
        entity.setSecuritySensitive(descriptor.securitySensitive());
        entity.setSanitizedParameters(sanitizedParams);
        entity.setSummary(truncate(dryRunPlan.summary(), 500));
        entity.setApprovalReason(truncate(approvalReq.approvalReason(), 500));
        entity.setCreatedAt(now);
        entity.setUpdatedAt(now);

        InfrastructureActionRequest saved = actionRequestRepository.save(entity);

        Map<String, Object> rawDetails = new LinkedHashMap<>();
        rawDetails.put("actionType", saved.getActionType().name());
        rawDetails.put("targetExternalResourceId", saved.getTargetExternalResourceId());
        rawDetails.put("approvalStatus", saved.getApprovalStatus().name());
        rawDetails.put("executionSupported", false);
        if (request.reason() != null && !request.reason().isBlank()) {
            rawDetails.put("requestReason", truncate(request.reason().trim(), 256));
        }

        InfrastructureActionAuditEvent initialEvent = new InfrastructureActionAuditEvent();
        initialEvent.setOrganizationId(organizationId);
        initialEvent.setActionRequestId(saved.getId());
        initialEvent.setActorUserId(userId);
        initialEvent.setEventType(InfrastructureActionAuditEventType.ACTION_REQUEST_CREATED);
        initialEvent.setPreviousState(null);
        initialEvent.setNewState(InfrastructureActionLifecycleStatus.PLANNED.name());
        initialEvent.setEventDetails(parameterSanitizer.sanitizeAuditDetails(rawDetails));
        initialEvent.setCreatedAt(now);

        auditEventRepository.save(initialEvent);

        log.info(
                "Infrastructure action request created organizationId={} connectionId={} requestId={} actionType={} lifecycleStatus={}",
                organizationId,
                cloudConnectionId,
                saved.getId(),
                saved.getActionType(),
                saved.getLifecycleStatus()
        );

        return toResponse(saved);
    }

    @Override
    @Transactional(readOnly = true)
    public PagedResponse<InfrastructureActionRequestResponse> getActionRequests(
            UUID userId,
            UUID organizationId,
            UUID cloudConnectionId,
            String approvalStatus,
            String lifecycleStatus,
            String actionType,
            int page,
            int size,
            String sortBy,
            String direction) {

        authorizationService.requireMembership(userId, organizationId);

        if (cloudConnectionId != null) {
            cloudConnectionRepository.findByIdAndOrganizationId(cloudConnectionId, organizationId)
                    .orElseThrow(() -> new ResourceNotFoundException("Cloud connection not found"));
        }

        InfrastructureActionApprovalStatus parsedApprovalStatus = parseOptionalEnum(
                approvalStatus, InfrastructureActionApprovalStatus.class, "approvalStatus");
        InfrastructureActionLifecycleStatus parsedLifecycleStatus = parseOptionalEnum(
                lifecycleStatus, InfrastructureActionLifecycleStatus.class, "lifecycleStatus");
        InfrastructureActionType parsedActionType = parseOptionalEnum(
                actionType, InfrastructureActionType.class, "actionType");

        String resolvedSortBy = resolveSortField(sortBy);
        Sort.Direction resolvedDirection = resolveSortDirection(direction);
        int safePage = Math.max(0, page);
        int safeSize = Math.max(1, Math.min(MAX_REQUESTS_PAGE_SIZE, size));

        PageRequest pageable = PageRequest.of(
                safePage,
                safeSize,
                Sort.by(resolvedDirection, resolvedSortBy).and(Sort.by(Sort.Direction.DESC, "id"))
        );

        Page<InfrastructureActionRequest> requestsPage = actionRequestRepository.findByOrganizationIdAndFilters(
                organizationId,
                cloudConnectionId,
                parsedApprovalStatus,
                parsedLifecycleStatus,
                parsedActionType,
                pageable
        );

        return PagedResponse.fromPage(requestsPage, this::toResponse);
    }

    @Override
    @Transactional(readOnly = true)
    public InfrastructureActionRequestResponse getActionRequest(
            UUID userId,
            UUID organizationId,
            UUID cloudConnectionId,
            UUID requestId) {

        authorizationService.requireMembership(userId, organizationId);

        InfrastructureActionRequest request = actionRequestRepository
                .findByIdAndOrganizationIdAndCloudConnectionId(requestId, organizationId, cloudConnectionId)
                .orElseThrow(() -> new ResourceNotFoundException("Infrastructure action request not found"));

        return toResponse(request);
    }

    @Override
    @Transactional(readOnly = true)
    public PagedResponse<InfrastructureActionAuditEventResponse> getActionRequestAudit(
            UUID userId,
            UUID organizationId,
            UUID cloudConnectionId,
            UUID requestId,
            int page,
            int size) {

        authorizationService.requireMembership(userId, organizationId);

        InfrastructureActionRequest request = actionRequestRepository
                .findByIdAndOrganizationIdAndCloudConnectionId(requestId, organizationId, cloudConnectionId)
                .orElseThrow(() -> new ResourceNotFoundException("Infrastructure action request not found"));

        int safePage = Math.max(0, page);
        int safeSize = Math.max(1, Math.min(MAX_AUDIT_PAGE_SIZE, size));

        Page<InfrastructureActionAuditEvent> eventsPage = auditEventRepository
                .findAllByOrganizationIdAndActionRequestIdOrderByCreatedAtAsc(
                        organizationId,
                        request.getId(),
                        PageRequest.of(safePage, safeSize)
                );

        Page<InfrastructureActionAuditEventResponse> mapped = eventsPage.map(this::toAuditResponse);
        return new PagedResponse<>(
                mapped.getContent(),
                mapped.getNumber(),
                mapped.getSize(),
                mapped.getTotalElements(),
                mapped.getTotalPages(),
                mapped.isFirst(),
                mapped.isLast(),
                mapped.hasNext(),
                mapped.hasPrevious()
        );
    }

    @Override
    @Transactional
    public InfrastructureActionRequestResponse cancelActionRequest(
            UUID userId,
            UUID organizationId,
            UUID cloudConnectionId,
            UUID requestId) {

        authorizationService.requireRole(userId, organizationId, OrganizationRole.ADMIN);

        InfrastructureActionRequest request = actionRequestRepository
                .findByIdAndOrganizationIdAndCloudConnectionIdForUpdate(requestId, organizationId, cloudConnectionId)
                .orElseThrow(() -> new ResourceNotFoundException("Infrastructure action request not found"));

        if (request.getLifecycleStatus() != InfrastructureActionLifecycleStatus.PLANNED) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "Action request cannot be cancelled from state " + request.getLifecycleStatus()
            );
        }

        if (request.getApprovalStatus() == InfrastructureActionApprovalStatus.APPROVED
                || request.getApprovalStatus() == InfrastructureActionApprovalStatus.REJECTED) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "Action request cannot be cancelled after approval decision " + request.getApprovalStatus()
            );
        }

        OffsetDateTime now = OffsetDateTime.now();
        if (request.getExpiresAt() != null && !request.getExpiresAt().isAfter(now)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Action request has expired");
        }

        if (executionRepository != null) {
            InfrastructureActionExecution activeExec = executionRepository
                    .findFirstByActionRequestIdAndOrganizationIdAndExecutionStatusIn(
                            requestId,
                            organizationId,
                            EnumSet.of(
                                    InfrastructureActionExecutionStatus.QUEUED,
                                    InfrastructureActionExecutionStatus.RUNNING,
                                    InfrastructureActionExecutionStatus.SUCCEEDED,
                                    InfrastructureActionExecutionStatus.UNKNOWN
                            )
                    )
                    .orElse(null);
            if (activeExec != null) {
                if (activeExec.getExecutionStatus() == InfrastructureActionExecutionStatus.QUEUED
                        && executionPersistenceService != null) {
                    executionPersistenceService.cancelQueuedExecution(
                            userId,
                            organizationId,
                            cloudConnectionId,
                            activeExec.getId(),
                            "Parent action request was cancelled before execution claim."
                    );
                } else {
                    throw new ResponseStatusException(
                            HttpStatus.CONFLICT,
                            "Action request cannot be cancelled while execution is " + activeExec.getExecutionStatus()
                    );
                }
            }
        }

        String previousState = request.getLifecycleStatus().name();
        request.setLifecycleStatus(InfrastructureActionLifecycleStatus.CANCELLED);
        if (request.getApprovalStatus() == InfrastructureActionApprovalStatus.REQUIRED
                || request.getApprovalStatus() == InfrastructureActionApprovalStatus.PENDING) {
            request.setApprovalStatus(InfrastructureActionApprovalStatus.CANCELLED);
        }
        request.setUpdatedAt(now);

        InfrastructureActionRequest saved = actionRequestRepository.save(request);

        InfrastructureActionAuditEvent cancelEvent = new InfrastructureActionAuditEvent();
        cancelEvent.setOrganizationId(organizationId);
        cancelEvent.setActionRequestId(saved.getId());
        cancelEvent.setActorUserId(userId);
        cancelEvent.setEventType(InfrastructureActionAuditEventType.ACTION_REQUEST_CANCELLED);
        cancelEvent.setPreviousState(previousState);
        cancelEvent.setNewState(InfrastructureActionLifecycleStatus.CANCELLED.name());
        cancelEvent.setEventDetails(parameterSanitizer.sanitizeAuditDetails(Map.of(
                "actionType", saved.getActionType().name(),
                "executionSupported", false
        )));
        cancelEvent.setCreatedAt(now);

        auditEventRepository.save(cancelEvent);

        log.info(
                "Infrastructure action request cancelled organizationId={} connectionId={} requestId={}",
                organizationId,
                cloudConnectionId,
                saved.getId()
        );

        return toResponse(saved);
    }

    @Override
    @Transactional
    public InfrastructureActionRequestResponse decideActionRequestApproval(
            UUID userId,
            UUID organizationId,
            UUID cloudConnectionId,
            UUID requestId,
            InfrastructureActionApprovalDecisionRequest decisionRequest) {

        OrganizationContext orgContext = authorizationService.requireMembership(userId, organizationId);

        if (decisionRequest == null || decisionRequest.decision() == null || decisionRequest.decision().isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Approval decision is required");
        }
        String normalizedDecision = decisionRequest.decision().trim().toUpperCase(Locale.ROOT);
        if (!"APPROVE".equals(normalizedDecision) && !"REJECT".equals(normalizedDecision)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "decision must be APPROVE or REJECT");
        }

        InfrastructureActionRequest request = actionRequestRepository
                .findByIdAndOrganizationIdAndCloudConnectionIdForUpdate(requestId, organizationId, cloudConnectionId)
                .orElseThrow(() -> new ResourceNotFoundException("Infrastructure action request not found"));

        if (request.getLifecycleStatus() != InfrastructureActionLifecycleStatus.PLANNED) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "Approval decision is not allowed when lifecycleStatus is " + request.getLifecycleStatus()
            );
        }

        OffsetDateTime now = OffsetDateTime.now();
        if (request.getExpiresAt() != null && !request.getExpiresAt().isAfter(now)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Action request has expired");
        }

        if (!request.isApprovalRequired()
                || request.getApprovalStatus() == InfrastructureActionApprovalStatus.NOT_REQUIRED) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "Action request does not require approval"
            );
        }

        if (request.getMinimumApproverRole() == null) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "Action request is missing minimum approver role policy"
            );
        }

        InfrastructureActionApprovalRequirement currentRequirement = request.getActionType() == null
                ? approvalPolicy.evaluate(null)
                : approvalPolicy.evaluateActionType(request.getActionType().name(), actionRegistry);
        if (currentRequirement.approvalRequired() && currentRequirement.minimumApproverRole() == null) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "Current approval policy is missing minimum approver role"
            );
        }

        OrganizationRole effectiveMinRole = request.getMinimumApproverRole();
        if (currentRequirement.minimumApproverRole() != null
                && currentRequirement.minimumApproverRole().hasAtLeast(effectiveMinRole)) {
            effectiveMinRole = currentRequirement.minimumApproverRole();
        }

        if (request.getApprovalStatus() != InfrastructureActionApprovalStatus.REQUIRED
                && request.getApprovalStatus() != InfrastructureActionApprovalStatus.PENDING) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "Action request approval has already been finalized with status " + request.getApprovalStatus()
            );
        }

        if (!orgContext.role().hasAtLeast(effectiveMinRole)) {
            throw new ResponseStatusException(
                    HttpStatus.FORBIDDEN,
                    "Requires " + effectiveMinRole + " role to decide approval"
            );
        }

        if (!approvalPolicy.isApproverDistinctFromRequester(request.getRequestedByUserId(), userId)) {
            throw new ResponseStatusException(
                    HttpStatus.FORBIDDEN,
                    "Requester cannot approve or reject their own action request"
            );
        }

        InfrastructureActionApprovalStatus previousApproval = request.getApprovalStatus();
        InfrastructureActionApprovalStatus newApproval = "APPROVE".equals(normalizedDecision)
                ? InfrastructureActionApprovalStatus.APPROVED
                : InfrastructureActionApprovalStatus.REJECTED;
        InfrastructureActionAuditEventType eventType = "APPROVE".equals(normalizedDecision)
                ? InfrastructureActionAuditEventType.ACTION_REQUEST_APPROVED
                : InfrastructureActionAuditEventType.ACTION_REQUEST_REJECTED;

        String cleanReason = decisionRequest.reason() == null || decisionRequest.reason().isBlank()
                ? null
                : truncate(decisionRequest.reason().trim(), 500);

        request.setApprovalStatus(newApproval);
        request.setDecidedByUserId(userId);
        request.setDecidedAt(now);
        request.setDecisionReason(cleanReason);
        request.setUpdatedAt(now);

        InfrastructureActionRequest saved = actionRequestRepository.save(request);

        Map<String, Object> rawDetails = new LinkedHashMap<>();
        rawDetails.put("decision", normalizedDecision);
        rawDetails.put("previousApprovalStatus", previousApproval.name());
        rawDetails.put("newApprovalStatus", newApproval.name());
        rawDetails.put("actorUserId", userId.toString());
        rawDetails.put("decidedAt", now.toString());
        rawDetails.put("executionSupported", false);
        if (cleanReason != null) {
            rawDetails.put("decisionReason", truncate(cleanReason, 256));
        }

        InfrastructureActionAuditEvent decisionEvent = new InfrastructureActionAuditEvent();
        decisionEvent.setOrganizationId(organizationId);
        decisionEvent.setActionRequestId(saved.getId());
        decisionEvent.setActorUserId(userId);
        decisionEvent.setEventType(eventType);
        decisionEvent.setPreviousState(previousApproval.name());
        decisionEvent.setNewState(newApproval.name());
        decisionEvent.setEventDetails(parameterSanitizer.sanitizeAuditDetails(rawDetails));
        decisionEvent.setCreatedAt(now);

        auditEventRepository.save(decisionEvent);

        log.info(
                "Infrastructure action request approval decided organizationId={} connectionId={} requestId={} decision={} approvalStatus={}",
                organizationId,
                cloudConnectionId,
                saved.getId(),
                normalizedDecision,
                newApproval
        );

        return toResponse(saved);
    }

    private InfrastructureActionRequestResponse toResponse(InfrastructureActionRequest entity) {
        return new InfrastructureActionRequestResponse(
                entity.getId(),
                entity.getOrganizationId(),
                entity.getCloudConnectionId(),
                entity.getTargetResourceId(),
                entity.getTargetExternalResourceId(),
                entity.getTargetResourceType(),
                entity.getActionType(),
                entity.getRequestedByUserId(),
                entity.getLifecycleStatus(),
                entity.getPlanStatus(),
                true,
                false,
                entity.isApprovalRequired(),
                entity.getApprovalStatus(),
                entity.getMinimumApproverRole(),
                entity.getMinimumExecutorRole(),
                entity.isSelfApprovalProhibited(),
                entity.isDestructive(),
                entity.isDisruptive(),
                entity.isSecuritySensitive(),
                entity.getSanitizedParameters() == null ? Map.of() : Map.copyOf(entity.getSanitizedParameters()),
                entity.getSummary(),
                entity.getApprovalReason(),
                entity.getDecidedByUserId(),
                entity.getDecidedAt(),
                entity.getDecisionReason(),
                entity.getExpiresAt(),
                entity.getCreatedAt(),
                entity.getUpdatedAt()
        );
    }

    private InfrastructureActionAuditEventResponse toAuditResponse(InfrastructureActionAuditEvent entity) {
        return new InfrastructureActionAuditEventResponse(
                entity.getId(),
                entity.getOrganizationId(),
                entity.getActionRequestId(),
                entity.getActorUserId(),
                entity.getEventType(),
                entity.getPreviousState(),
                entity.getNewState(),
                entity.getEventDetails() == null ? Map.of() : Map.copyOf(entity.getEventDetails()),
                entity.getCreatedAt()
        );
    }

    private String truncate(String value, int maxLen) {
        if (value == null) {
            return null;
        }
        return value.length() <= maxLen ? value : value.substring(0, maxLen);
    }

    private <E extends Enum<E>> E parseOptionalEnum(String rawValue, Class<E> enumType, String fieldName) {
        if (rawValue == null || rawValue.isBlank()) {
            return null;
        }
        try {
            return Enum.valueOf(enumType, rawValue.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Unsupported " + fieldName + ": " + rawValue.trim()
            );
        }
    }

    private String resolveSortField(String sortBy) {
        if (sortBy == null || sortBy.isBlank()) {
            return "createdAt";
        }
        String trimmed = sortBy.trim();
        if (!ALLOWED_REQUEST_SORT_FIELDS.contains(trimmed)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Unsupported sortBy field: " + trimmed);
        }
        return trimmed;
    }

    private Sort.Direction resolveSortDirection(String direction) {
        if (direction == null || direction.isBlank()) {
            return Sort.Direction.DESC;
        }
        String normalized = direction.trim().toLowerCase(Locale.ROOT);
        return switch (normalized) {
            case "asc" -> Sort.Direction.ASC;
            case "desc" -> Sort.Direction.DESC;
            default -> throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Unsupported sort direction: " + direction.trim()
            );
        };
    }
}