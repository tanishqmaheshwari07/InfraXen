package com.infraxen.cloud.messaging;

import com.infraxen.cloud.actions.ActionExecutionExecutorRegistry;
import com.infraxen.cloud.actions.ExecutionRevalidationResult;
import com.infraxen.cloud.actions.InfrastructureActionApprovalDecision;
import com.infraxen.cloud.actions.InfrastructureActionApprovalPolicy;
import com.infraxen.cloud.actions.InfrastructureActionApprovalStatus;
import com.infraxen.cloud.actions.InfrastructureActionAuditEventType;
import com.infraxen.cloud.actions.InfrastructureActionDescriptor;
import com.infraxen.cloud.actions.InfrastructureActionExecutionCommand;
import com.infraxen.cloud.actions.InfrastructureActionExecutionProperties;
import com.infraxen.cloud.actions.InfrastructureActionExecutionResult;
import com.infraxen.cloud.actions.InfrastructureActionExecutionSnapshot;
import com.infraxen.cloud.actions.InfrastructureActionExecutionStatus;
import com.infraxen.cloud.actions.InfrastructureActionExecutor;
import com.infraxen.cloud.actions.InfrastructureActionFreshnessRevalidator;
import com.infraxen.cloud.actions.InfrastructureActionLifecycleStatus;
import com.infraxen.cloud.actions.InfrastructureActionRegistry;
import com.infraxen.cloud.entity.CloudConnection;
import com.infraxen.cloud.entity.CloudResource;
import com.infraxen.cloud.entity.CloudResourceRelationship;
import com.infraxen.cloud.entity.InfrastructureActionExecution;
import com.infraxen.cloud.entity.InfrastructureActionRequest;
import com.infraxen.cloud.repository.CloudConnectionRepository;
import com.infraxen.cloud.repository.CloudResourceRelationshipRepository;
import com.infraxen.cloud.repository.CloudResourceRepository;
import com.infraxen.cloud.repository.InfrastructureActionExecutionRepository;
import com.infraxen.cloud.repository.InfrastructureActionRequestRepository;
import com.infraxen.cloud.service.InfrastructureActionExecutionPersistenceService;
import com.infraxen.cloud.service.impl.ActionExecutionAuditService;
import com.infraxen.organization.entity.OrganizationRole;
import com.infraxen.organization.security.OrganizationContext;
import com.infraxen.organization.service.OrganizationAuthorizationService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

@Service
public class ActionExecutionWorkerService {

    private static final Logger log = LoggerFactory.getLogger(ActionExecutionWorkerService.class);
    private static final Duration DEFAULT_LEASE_DURATION = Duration.ofMinutes(5);
    static final int LEASE_RECOVERY_BATCH_SIZE = 100;
    static final int MAX_LEASE_RECOVERY_BATCHES = 10;

    private final InfrastructureActionExecutionRepository executionRepository;
    private final InfrastructureActionRequestRepository actionRequestRepository;
    private final CloudConnectionRepository cloudConnectionRepository;
    private final CloudResourceRepository cloudResourceRepository;
    private final CloudResourceRelationshipRepository cloudResourceRelationshipRepository;
    private final OrganizationAuthorizationService authorizationService;
    private final InfrastructureActionExecutionPersistenceService persistenceService;
    private final InfrastructureActionRegistry actionRegistry;
    private final ActionExecutionExecutorRegistry executorRegistry;
    private final InfrastructureActionExecutionProperties executionProperties;
    private final InfrastructureActionFreshnessRevalidator freshnessRevalidator;
    private final PlatformTransactionManager transactionManager;
    private final ActionExecutionAuditService auditService;

    public ActionExecutionWorkerService(
            InfrastructureActionExecutionRepository executionRepository,
            InfrastructureActionRequestRepository actionRequestRepository,
            CloudConnectionRepository cloudConnectionRepository,
            CloudResourceRepository cloudResourceRepository,
            CloudResourceRelationshipRepository cloudResourceRelationshipRepository,
            OrganizationAuthorizationService authorizationService,
            InfrastructureActionExecutionPersistenceService persistenceService,
            InfrastructureActionRegistry actionRegistry,
            ActionExecutionExecutorRegistry executorRegistry,
            InfrastructureActionExecutionProperties executionProperties,
            InfrastructureActionFreshnessRevalidator freshnessRevalidator,
            PlatformTransactionManager transactionManager) {
        this(
                executionRepository,
                actionRequestRepository,
                cloudConnectionRepository,
                cloudResourceRepository,
                cloudResourceRelationshipRepository,
                authorizationService,
                persistenceService,
                actionRegistry,
                executorRegistry,
                executionProperties,
                freshnessRevalidator,
                transactionManager,
                null
        );
    }

    @Autowired
    public ActionExecutionWorkerService(
            InfrastructureActionExecutionRepository executionRepository,
            InfrastructureActionRequestRepository actionRequestRepository,
            CloudConnectionRepository cloudConnectionRepository,
            CloudResourceRepository cloudResourceRepository,
            CloudResourceRelationshipRepository cloudResourceRelationshipRepository,
            OrganizationAuthorizationService authorizationService,
            InfrastructureActionExecutionPersistenceService persistenceService,
            InfrastructureActionRegistry actionRegistry,
            ActionExecutionExecutorRegistry executorRegistry,
            InfrastructureActionExecutionProperties executionProperties,
            InfrastructureActionFreshnessRevalidator freshnessRevalidator,
            PlatformTransactionManager transactionManager,
            ActionExecutionAuditService auditService) {
        this.executionRepository = executionRepository;
        this.actionRequestRepository = actionRequestRepository;
        this.cloudConnectionRepository = cloudConnectionRepository;
        this.cloudResourceRepository = cloudResourceRepository;
        this.cloudResourceRelationshipRepository = cloudResourceRelationshipRepository;
        this.authorizationService = authorizationService;
        this.persistenceService = persistenceService;
        this.actionRegistry = actionRegistry;
        this.executorRegistry = executorRegistry;
        this.executionProperties = executionProperties;
        this.freshnessRevalidator = freshnessRevalidator;
        this.transactionManager = transactionManager;
        this.auditService = auditService;
    }

    public enum ProcessingOutcome {
        EXECUTED,
        DUPLICATE_IGNORED,
        REJECTED_POLICY_OR_DISABLED,
        NOT_FOUND
    }

    public ProcessingOutcome processExecutionMessage(
            ActionExecutionJobMessage message,
            String workerId) {

        if (message == null
                || message.executionId() == null
                || message.organizationId() == null
                || message.cloudConnectionId() == null) {
            return ProcessingOutcome.NOT_FOUND;
        }

        final String safeWorkerId = normalizeWorkerId(workerId);
        ClaimContext claim = claimAndRevalidateUnderLock(
                message.organizationId(),
                message.cloudConnectionId(),
                message.executionId(),
                safeWorkerId
        );

        if (claim.outcome() != ProcessingOutcome.EXECUTED) {
            return claim.outcome();
        }

        InfrastructureActionExecutor executor = executorRegistry
                .findExecutor(claim.command().actionType())
                .orElse(null);
        if (executor == null) {
            persistenceService.recordExecutionOutcome(
                    message.organizationId(),
                    message.cloudConnectionId(),
                    message.executionId(),
                    new InfrastructureActionExecutionResult(
                            InfrastructureActionExecutionStatus.FAILED,
                            "EXECUTOR_UNAVAILABLE",
                            "EXECUTOR_UNREGISTERED",
                            "No executor is registered for action type " + claim.command().actionType(),
                            Map.of()
                    )
            );
            return ProcessingOutcome.REJECTED_POLICY_OR_DISABLED;
        }

        DispatchAuthorizationResult dispatchAuth;
        try {
            dispatchAuth = authorizeExecutorDispatch(
                    message.organizationId(),
                    message.cloudConnectionId(),
                    message.executionId(),
                    safeWorkerId,
                    OffsetDateTime.now()
            );
        } catch (Exception ex) {
            log.error(
                    "Executor dispatch authorization failed executionId={} organizationId={} connectionId={} error={}",
                    message.executionId(),
                    message.organizationId(),
                    message.cloudConnectionId(),
                    ex.getClass().getSimpleName()
            );
            return ProcessingOutcome.REJECTED_POLICY_OR_DISABLED;
        }

        if (dispatchAuth == null || !dispatchAuth.authorized()) {
            log.warn(
                    "Executor dispatch denied executionId={} organizationId={} connectionId={} reason={} status={}",
                    message.executionId(),
                    message.organizationId(),
                    message.cloudConnectionId(),
                    dispatchAuth != null ? dispatchAuth.reasonCode() : "NULL_RESULT",
                    dispatchAuth != null ? dispatchAuth.observedStatus() : null
            );
            if (dispatchAuth != null
                    && !dispatchAuth.settledPreDispatchFailure()
                    && dispatchAuth.observedStatus() != null
                    && dispatchAuth.observedStatus() != InfrastructureActionExecutionStatus.RUNNING) {
                return ProcessingOutcome.DUPLICATE_IGNORED;
            }
            return ProcessingOutcome.REJECTED_POLICY_OR_DISABLED;
        }

        InfrastructureActionExecutionResult result;
        try {
            result = executor.execute(claim.command());
        } catch (Exception ex) {
            log.error(
                    "Executor threw exception executionId={} organizationId={} connectionId={} type={}",
                    message.executionId(),
                    message.organizationId(),
                    message.cloudConnectionId(),
                    ex.getClass().getSimpleName()
            );
            result = new InfrastructureActionExecutionResult(
                    InfrastructureActionExecutionStatus.UNKNOWN,
                    "EXECUTOR_EXCEPTION_UNCERTAIN",
                    "EXECUTOR_EXCEPTION",
                    "Executor failed after dispatch (" + ex.getClass().getSimpleName() + "); outcome is uncertain.",
                    Map.of("exceptionType", ex.getClass().getSimpleName())
            );
        }

        if (result == null) {
            result = new InfrastructureActionExecutionResult(
                    InfrastructureActionExecutionStatus.UNKNOWN,
                    "EXECUTOR_NULL_RESULT",
                    "EXECUTOR_NULL_RESULT",
                    "Executor returned no outcome after dispatch; outcome is uncertain.",
                    Map.of()
            );
        }

        try {
            persistenceService.recordExecutionOutcome(
                    message.organizationId(),
                    message.cloudConnectionId(),
                    message.executionId(),
                    result
            );
            return ProcessingOutcome.EXECUTED;
        } catch (ResponseStatusException ex) {
            if (ex.getStatusCode() == HttpStatus.CONFLICT) {
                log.warn(
                        "Skipping late worker outcome write due to concurrent state transition executionId={} organizationId={} connectionId={} detail={}",
                        message.executionId(),
                        message.organizationId(),
                        message.cloudConnectionId(),
                        ex.getReason()
                );
                return ProcessingOutcome.DUPLICATE_IGNORED;
            }
            throw ex;
        }
    }

    public int recoverExpiredLeases(OffsetDateTime now) {
        OffsetDateTime cutoff = now != null ? now : OffsetDateTime.now();
        int recovered = 0;
        OffsetDateTime cursorLeaseExpiresAt = null;
        UUID cursorId = null;

        for (int batchIndex = 0; batchIndex < MAX_LEASE_RECOVERY_BATCHES; batchIndex++) {
            List<InfrastructureActionExecution> expiredCandidates = (cursorLeaseExpiresAt == null)
                    ? executionRepository.findByExecutionStatusAndLeaseExpiresAtLessThanEqualOrderByLeaseExpiresAtAscIdAsc(
                            InfrastructureActionExecutionStatus.RUNNING,
                            cutoff,
                            org.springframework.data.domain.PageRequest.of(0, LEASE_RECOVERY_BATCH_SIZE)
                    )
                    : executionRepository.findExpiredLeasesAfterCursor(
                            InfrastructureActionExecutionStatus.RUNNING,
                            cutoff,
                            cursorLeaseExpiresAt,
                            cursorId,
                            org.springframework.data.domain.PageRequest.of(0, LEASE_RECOVERY_BATCH_SIZE)
                    );

            if (expiredCandidates == null || expiredCandidates.isEmpty()) {
                break;
            }

            for (InfrastructureActionExecution candidate : expiredCandidates) {
                try {
                    if (recoverSingleExpiredLease(
                            candidate.getOrganizationId(),
                            candidate.getCloudConnectionId(),
                            candidate.getId(),
                            cutoff)) {
                        recovered++;
                    }
                } catch (Exception ex) {
                    log.error(
                            "Lease recovery item failed executionId={} organizationId={} connectionId={} error={}",
                            candidate.getId(),
                            candidate.getOrganizationId(),
                            candidate.getCloudConnectionId(),
                            com.infraxen.cloud.actions.SensitiveDataSanitizer.sanitizeThrowableSummary(ex, 160)
                    );
                }
            }

            if (expiredCandidates.size() < LEASE_RECOVERY_BATCH_SIZE) {
                break;
            }
            InfrastructureActionExecution last = expiredCandidates.get(expiredCandidates.size() - 1);
            if (last.getLeaseExpiresAt() == null || last.getId() == null) {
                break;
            }
            cursorLeaseExpiresAt = last.getLeaseExpiresAt();
            cursorId = last.getId();
        }
        return recovered;
    }

    private ClaimContext claimAndRevalidateUnderLock(
            UUID organizationId,
            UUID cloudConnectionId,
            UUID executionId,
            String workerId) {

        return executeInNewTx(() -> {
            // Scalar projection avoids caching InfrastructureActionExecution in Hibernate's
            // L1 persistence context before PESSIMISTIC_WRITE, while enforcing canonical
            // lock ordering: InfrastructureActionRequest -> InfrastructureActionExecution.
            UUID actionRequestId = executionRepository
                    .findActionRequestIdByIdAndOrganizationIdAndCloudConnectionId(
                            executionId, organizationId, cloudConnectionId)
                    .orElse(null);

            if (actionRequestId == null) {
                return new ClaimContext(ProcessingOutcome.NOT_FOUND, null);
            }

            InfrastructureActionRequest request = actionRequestRepository
                    .findByIdAndOrganizationIdAndCloudConnectionIdForUpdate(
                            actionRequestId, organizationId, cloudConnectionId)
                    .orElse(null);

            InfrastructureActionExecution execution = executionRepository
                    .findByIdAndOrganizationIdAndCloudConnectionIdForUpdate(
                            executionId, organizationId, cloudConnectionId)
                    .orElse(null);

            if (execution == null) {
                return new ClaimContext(ProcessingOutcome.NOT_FOUND, null);
            }

            if (execution.getExecutionStatus() != InfrastructureActionExecutionStatus.QUEUED) {
                return new ClaimContext(ProcessingOutcome.DUPLICATE_IGNORED, null);
            }

            OffsetDateTime now = OffsetDateTime.now();
            persistenceService.claimQueuedExecution(
                    organizationId,
                    cloudConnectionId,
                    executionId,
                    workerId,
                    now.plus(DEFAULT_LEASE_DURATION)
            );

            if (executionProperties == null
                    || !executionProperties.isActionExecutionEnabled(execution.getActionType())) {
                return failClosed(
                        organizationId,
                        cloudConnectionId,
                        executionId,
                        "EXECUTION_DISABLED",
                        "EXECUTION_DISABLED",
                        "Infrastructure action execution is disabled by server configuration."
                );
            }

            if (request == null) {
                return failClosed(
                        organizationId,
                        cloudConnectionId,
                        executionId,
                        "REQUEST_NOT_FOUND",
                        "REQUEST_NOT_FOUND",
                        "Persisted action request was not found in tenant/connection scope."
                );
            }

            // Query current DB organization membership & roles (never trust persisted role snapshots as current authority)
            OrganizationContext actorOrgContext = resolveCurrentMembership(
                    execution.getTriggeredByUserId(), organizationId);
            boolean actorAuthenticated = actorOrgContext != null;
            boolean actorMember = actorOrgContext != null;
            OrganizationRole currentActorRole = actorOrgContext != null ? actorOrgContext.role() : null;

            OrganizationRole currentDeciderRole = null;
            if (request.getDecidedByUserId() != null) {
                OrganizationContext deciderOrgContext = resolveCurrentMembership(
                        request.getDecidedByUserId(), organizationId);
                if (deciderOrgContext != null) {
                    currentDeciderRole = deciderOrgContext.role();
                }
            }

            CloudConnection connection = cloudConnectionRepository
                    .findByIdAndOrganizationId(cloudConnectionId, organizationId)
                    .orElse(null);
            if (connection == null) {
                return failClosed(
                        organizationId,
                        cloudConnectionId,
                        executionId,
                        "INELIGIBLE_CONNECTION",
                        "INELIGIBLE_CONNECTION",
                        "Cloud connection was not found in organization scope."
                );
            }

            if (!Objects.equals(connection.getRegion(), execution.getAwsRegion())
                    || (execution.getAwsAccountId() != null
                    && !Objects.equals(connection.getAccountId(), execution.getAwsAccountId()))) {
                return failClosed(
                        organizationId,
                        cloudConnectionId,
                        executionId,
                        "INELIGIBLE_CONNECTION",
                        "CONNECTION_CONTEXT_MISMATCH",
                        "Cloud connection account or region no longer matches execution snapshot."
                );
            }

            CloudResource targetResource = execution.getTargetResourceId() == null
                    ? null
                    : cloudResourceRepository
                            .findByIdAndCloudConnectionId(execution.getTargetResourceId(), cloudConnectionId)
                            .orElse(null);

            List<CloudResource> connectionResources = cloudResourceRepository
                    .findAllByCloudConnectionId(cloudConnectionId);
            if (connectionResources == null) {
                connectionResources = List.of();
            }
            List<CloudResourceRelationship> connectionRelationships = cloudResourceRelationshipRepository
                    .findAllByOrganizationIdAndCloudConnectionId(organizationId, cloudConnectionId);
            if (connectionRelationships == null) {
                connectionRelationships = List.of();
            }

            InfrastructureActionExecutionSnapshot snapshot;
            try {
                snapshot = new InfrastructureActionExecutionSnapshot(
                        execution.getSnapshotVersion(),
                        execution.getOrganizationId(),
                        execution.getCloudConnectionId(),
                        execution.getActionRequestId(),
                        execution.getActionType(),
                        execution.getTargetResourceId(),
                        execution.getTargetExternalResourceId(),
                        execution.getTargetResourceType(),
                        execution.getApprovedParametersSnapshot(),
                        request.getRequestedByUserId(),
                        request.getDecidedByUserId(),
                        request.getDecidedAt(),
                        request.getExpiresAt(),
                        connection.getLastSuccessfulSyncAt(),
                        execution.getSnapshotDigest(),
                        execution.getCreatedAt()
                );
            } catch (RuntimeException ex) {
                return failClosed(
                        organizationId,
                        cloudConnectionId,
                        executionId,
                        "INELIGIBLE_SNAPSHOT",
                        "SNAPSHOT_MALFORMED",
                        "Persisted execution snapshot is incomplete or malformed."
                );
            }

            ExecutionRevalidationResult revalidation = freshnessRevalidator.revalidate(
                    snapshot,
                    request,
                    connection,
                    targetResource,
                    connectionResources,
                    connectionRelationships,
                    execution.getTriggeredByUserId(),
                    currentActorRole,
                    currentDeciderRole,
                    actorAuthenticated,
                    actorMember,
                    now
            );

            if (!revalidation.eligible()) {
                String code = revalidation.status().name();
                String reason = String.join("; ", revalidation.failureReasons());
                return failClosed(organizationId, cloudConnectionId, executionId, code, code, reason);
            }

            InfrastructureActionDescriptor descriptor = actionRegistry
                    .findDescriptor(execution.getActionType().name())
                    .orElse(null);
            if (descriptor == null) {
                return failClosed(
                        organizationId,
                        cloudConnectionId,
                        executionId,
                        "UNSUPPORTED_ACTION",
                        "UNSUPPORTED_ACTION",
                        "Action type is not registered."
                );
            }

            InfrastructureActionApprovalDecision decision = request.isApprovalRequired()
                    ? new InfrastructureActionApprovalDecision(
                            request.getApprovalStatus(),
                            request.getDecidedByUserId(),
                            currentDeciderRole,
                            request.getDecisionReason(),
                            request.getDecidedAt(),
                            request.getExpiresAt()
                    )
                    : null;

            InfrastructureActionApprovalPolicy.ServerSideExecutionContext ctx =
                    new InfrastructureActionApprovalPolicy.ServerSideExecutionContext(
                            actorAuthenticated,
                            actorMember,
                            execution.getTriggeredByUserId(),
                            currentActorRole,
                            true,
                            descriptor,
                            request.getPlanStatus(),
                            request.getRequestedByUserId(),
                            decision,
                            true,
                            now
                    );

            InfrastructureActionExecutionCommand cmd = new InfrastructureActionExecutionCommand(
                    execution.getId(),
                    execution.getOrganizationId(),
                    execution.getCloudConnectionId(),
                    execution.getActionRequestId(),
                    UUID.nameUUIDFromBytes(execution.getIdempotencyKey().getBytes(StandardCharsets.UTF_8)),
                    execution.getActionType(),
                    execution.getTargetResourceId(),
                    execution.getTargetExternalResourceId(),
                    execution.getTargetResourceType(),
                    execution.getAwsAccountId(),
                    execution.getAwsRegion(),
                    snapshot.approvedParameters(),
                    ctx
            );

            return new ClaimContext(ProcessingOutcome.EXECUTED, cmd);
        });
    }

    private ClaimContext failClosed(
            UUID organizationId,
            UUID cloudConnectionId,
            UUID executionId,
            String verificationStatus,
            String failureCode,
            String failureMessage) {
        persistenceService.recordExecutionOutcome(
                organizationId,
                cloudConnectionId,
                executionId,
                new InfrastructureActionExecutionResult(
                        InfrastructureActionExecutionStatus.FAILED,
                        verificationStatus,
                        failureCode,
                        failureMessage,
                        Map.of()
                )
        );
        return new ClaimContext(ProcessingOutcome.REJECTED_POLICY_OR_DISABLED, null);
    }

    private OrganizationContext resolveCurrentMembership(UUID userId, UUID organizationId) {
        if (userId == null || organizationId == null) {
            return null;
        }
        try {
            return authorizationService.requireMembership(userId, organizationId);
        } catch (RuntimeException ex) {
            return null;
        }
    }

    public DispatchAuthorizationResult authorizeExecutorDispatch(
            UUID organizationId,
            UUID cloudConnectionId,
            UUID executionId,
            String workerId,
            OffsetDateTime now) {
        OffsetDateTime checkTime = now != null ? now : OffsetDateTime.now();
        final String safeWorkerId = normalizeWorkerId(workerId);

        DispatchAuthorizationResult result = executeInNewTx(() -> {
            if (executionProperties == null || !executionProperties.isExecutionEnabled()) {
                return settleOwnedPreDispatchIfRunning(
                        organizationId,
                        cloudConnectionId,
                        executionId,
                        safeWorkerId,
                        "EXECUTION_DISABLED",
                        "Infrastructure action execution is disabled by server configuration."
                );
            }

            UUID actionRequestId = executionRepository
                    .findActionRequestIdByIdAndOrganizationIdAndCloudConnectionId(
                            executionId, organizationId, cloudConnectionId)
                    .orElse(null);

            InfrastructureActionRequest request = actionRequestId == null
                    ? null
                    : actionRequestRepository
                            .findByIdAndOrganizationIdAndCloudConnectionIdForUpdate(
                                    actionRequestId, organizationId, cloudConnectionId)
                            .orElse(null);

            // Canonical lock order: Request -> Execution
            InfrastructureActionExecution execution = executionRepository
                    .findByIdAndOrganizationIdAndCloudConnectionIdForUpdate(
                            executionId, organizationId, cloudConnectionId)
                    .orElse(null);

            if (execution == null) {
                return DispatchAuthorizationResult.denied("EXECUTION_NOT_FOUND", null);
            }
            if (execution.getExecutionStatus() != InfrastructureActionExecutionStatus.RUNNING) {
                return DispatchAuthorizationResult.denied(
                        "INVALID_STATUS_" + execution.getExecutionStatus(),
                        execution.getExecutionStatus()
                );
            }
            if (!safeWorkerId.equals(execution.getWorkerId())) {
                return DispatchAuthorizationResult.denied("WORKER_MISMATCH", execution.getExecutionStatus());
            }
            if (execution.getExecutorDispatchedAt() != null) {
                return DispatchAuthorizationResult.denied("ALREADY_DISPATCHED", execution.getExecutionStatus());
            }
            if (execution.getLeaseExpiresAt() == null || !execution.getLeaseExpiresAt().isAfter(checkTime)) {
                return denyAndSettlePreDispatch(
                        organizationId,
                        cloudConnectionId,
                        executionId,
                        "LEASE_EXPIRED",
                        "Worker lease expired before executor dispatch."
                );
            }
            if (!executionProperties.isActionExecutionEnabled(execution.getActionType())) {
                return denyAndSettlePreDispatch(
                        organizationId,
                        cloudConnectionId,
                        executionId,
                        "ACTION_NOT_ALLOWLISTED",
                        "Action type is not allowlisted for execution."
                );
            }
            if (request == null
                    || request.getLifecycleStatus() != InfrastructureActionLifecycleStatus.PLANNED
                    || (request.getExpiresAt() != null && !request.getExpiresAt().isAfter(checkTime))
                    || (request.isApprovalRequired()
                            && request.getApprovalStatus() != InfrastructureActionApprovalStatus.APPROVED)) {
                return denyAndSettlePreDispatch(
                        organizationId,
                        cloudConnectionId,
                        executionId,
                        "REQUEST_INVALID_OR_EXPIRED",
                        "Action request is cancelled, rejected, unapproved, or expired."
                );
            }

            CloudConnection connection = cloudConnectionRepository
                    .findByIdAndOrganizationId(cloudConnectionId, organizationId)
                    .orElse(null);
            if (connection == null
                    || !"AWS".equalsIgnoreCase(connection.getProvider() != null ? connection.getProvider().trim() : "")
                    || !"ACTIVE".equalsIgnoreCase(connection.getStatus() != null ? connection.getStatus().trim() : "")
                    || !Objects.equals(connection.getRegion(), execution.getAwsRegion())
                    || (execution.getAwsAccountId() != null
                            && !Objects.equals(connection.getAccountId(), execution.getAwsAccountId()))) {
                return denyAndSettlePreDispatch(
                        organizationId,
                        cloudConnectionId,
                        executionId,
                        "INELIGIBLE_CONNECTION",
                        "Cloud connection is no longer ACTIVE or no longer matches execution context."
                );
            }

            execution.setExecutorDispatchedAt(checkTime);
            execution.setUpdatedAt(checkTime);
            executionRepository.saveAndFlush(execution);
            return DispatchAuthorizationResult.allowed();
        });

        return result != null
                ? result
                : DispatchAuthorizationResult.denied("NULL_AUTHORIZATION_RESULT", null);
    }

    private DispatchAuthorizationResult settleOwnedPreDispatchIfRunning(
            UUID organizationId,
            UUID cloudConnectionId,
            UUID executionId,
            String safeWorkerId,
            String reasonCode,
            String detailMessage) {
        UUID actionRequestId = executionRepository
                .findActionRequestIdByIdAndOrganizationIdAndCloudConnectionId(
                        executionId, organizationId, cloudConnectionId)
                .orElse(null);
        if (actionRequestId != null) {
            actionRequestRepository.findByIdAndOrganizationIdAndCloudConnectionIdForUpdate(
                    actionRequestId, organizationId, cloudConnectionId);
        }
        InfrastructureActionExecution execution = executionRepository
                .findByIdAndOrganizationIdAndCloudConnectionIdForUpdate(
                        executionId, organizationId, cloudConnectionId)
                .orElse(null);
        if (execution != null
                && execution.getExecutionStatus() == InfrastructureActionExecutionStatus.RUNNING
                && safeWorkerId.equals(execution.getWorkerId())
                && execution.getExecutorDispatchedAt() == null) {
            return denyAndSettlePreDispatch(organizationId, cloudConnectionId, executionId, reasonCode, detailMessage);
        }
        return DispatchAuthorizationResult.denied(reasonCode, execution != null ? execution.getExecutionStatus() : null);
    }

    private DispatchAuthorizationResult denyAndSettlePreDispatch(
            UUID organizationId,
            UUID cloudConnectionId,
            UUID executionId,
            String reasonCode,
            String detailMessage) {
        persistenceService.recordExecutionOutcome(
                organizationId,
                cloudConnectionId,
                executionId,
                new InfrastructureActionExecutionResult(
                        InfrastructureActionExecutionStatus.FAILED,
                        reasonCode,
                        reasonCode,
                        detailMessage,
                        Map.of("preDispatchFailure", true)
                )
        );
        return DispatchAuthorizationResult.deniedPreDispatch(reasonCode, InfrastructureActionExecutionStatus.FAILED);
    }

    private String normalizeWorkerId(String workerId) {
        if (workerId == null || workerId.isBlank()) {
            return "worker-default";
        }
        String sanitized = com.infraxen.cloud.actions.SensitiveDataSanitizer.sanitizeForLog(workerId, 80);
        return sanitized.isBlank() ? "worker-default" : sanitized;
    }

    public record DispatchAuthorizationResult(
            boolean authorized,
            String reasonCode,
            InfrastructureActionExecutionStatus observedStatus,
            boolean settledPreDispatchFailure
    ) {
        static DispatchAuthorizationResult allowed() {
            return new DispatchAuthorizationResult(true, "AUTHORIZED", InfrastructureActionExecutionStatus.RUNNING, false);
        }

        static DispatchAuthorizationResult denied(
                String reasonCode,
                InfrastructureActionExecutionStatus observedStatus) {
            return new DispatchAuthorizationResult(false, reasonCode, observedStatus, false);
        }

        static DispatchAuthorizationResult deniedPreDispatch(
                String reasonCode,
                InfrastructureActionExecutionStatus observedStatus) {
            return new DispatchAuthorizationResult(false, reasonCode, observedStatus, true);
        }
    }

    private boolean recoverSingleExpiredLease(
            UUID organizationId,
            UUID cloudConnectionId,
            UUID executionId,
            OffsetDateTime cutoff) {

        return Boolean.TRUE.equals(executeInNewTx(() -> {
            UUID actionRequestId = executionRepository
                    .findActionRequestIdByIdAndOrganizationIdAndCloudConnectionId(
                            executionId, organizationId, cloudConnectionId)
                    .orElse(null);
            if (actionRequestId != null) {
                // Canonical lock order: Request -> Execution
                actionRequestRepository.findByIdAndOrganizationIdAndCloudConnectionIdForUpdate(
                        actionRequestId, organizationId, cloudConnectionId);
            }

            InfrastructureActionExecution execution = executionRepository
                    .findByIdAndOrganizationIdAndCloudConnectionIdForUpdate(
                            executionId, organizationId, cloudConnectionId)
                    .orElse(null);

            if (execution == null
                    || execution.getExecutionStatus() != InfrastructureActionExecutionStatus.RUNNING
                    || execution.getLeaseExpiresAt() == null
                    || execution.getLeaseExpiresAt().isAfter(cutoff)) {
                return false;
            }

            if (execution.getExecutorDispatchedAt() == null) {
                persistenceService.recordExecutionOutcome(
                        organizationId,
                        cloudConnectionId,
                        executionId,
                        new InfrastructureActionExecutionResult(
                                InfrastructureActionExecutionStatus.FAILED,
                                "LEASE_EXPIRED_PRE_DISPATCH",
                                "WORKER_LEASE_EXPIRED_PRE_DISPATCH",
                                "Worker lease expired before executor dispatch.",
                                Map.of("preDispatchFailure", true)
                        )
                );
                if (auditService != null) {
                    auditService.recordExecutionEvent(
                            organizationId,
                            execution.getActionRequestId(),
                            executionId,
                            null,
                            "SYSTEM_LEASE_REAPER",
                            InfrastructureActionAuditEventType.EXECUTION_LEASE_RECOVERED,
                            InfrastructureActionExecutionStatus.RUNNING.name(),
                            InfrastructureActionExecutionStatus.FAILED.name(),
                            Map.of("preDispatchFailure", true, "attemptCount", execution.getAttemptCount()),
                            "exec:" + executionId + ":LEASE_RECOVERED:attempt-" + execution.getAttemptCount()
                    );
                }
            } else {
                persistenceService.recordExecutionOutcome(
                        organizationId,
                        cloudConnectionId,
                        executionId,
                        new InfrastructureActionExecutionResult(
                                InfrastructureActionExecutionStatus.UNKNOWN,
                                "LEASE_EXPIRED_UNCERTAIN",
                                "WORKER_LEASE_EXPIRED_UNCERTAIN",
                                "Worker lease expired after executor dispatch; outcome is uncertain and requires reconciliation.",
                                Map.of("preDispatchFailure", false, "requiresReconciliation", true)
                        )
                );
                if (auditService != null) {
                    auditService.recordExecutionEvent(
                            organizationId,
                            execution.getActionRequestId(),
                            executionId,
                            null,
                            "SYSTEM_LEASE_REAPER",
                            InfrastructureActionAuditEventType.EXECUTION_LEASE_RECOVERED,
                            InfrastructureActionExecutionStatus.RUNNING.name(),
                            InfrastructureActionExecutionStatus.UNKNOWN.name(),
                            Map.of("preDispatchFailure", false, "requiresReconciliation", true, "attemptCount", execution.getAttemptCount()),
                            "exec:" + executionId + ":LEASE_RECOVERED:attempt-" + execution.getAttemptCount()
                    );
                }
            }
            return true;
        }));
    }

    private <T> T executeInNewTx(java.util.function.Supplier<T> action) {
        TransactionTemplate template = new TransactionTemplate(transactionManager);
        template.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        return template.execute(status -> action.get());
    }

    private record ClaimContext(
            ProcessingOutcome outcome,
            InfrastructureActionExecutionCommand command
    ) {
    }
}
