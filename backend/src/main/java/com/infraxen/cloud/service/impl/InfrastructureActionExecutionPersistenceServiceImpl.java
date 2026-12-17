package com.infraxen.cloud.service.impl;

import com.infraxen.cloud.actions.InfrastructureActionApprovalStatus;
import com.infraxen.cloud.actions.InfrastructureActionAuditEventType;
import com.infraxen.cloud.actions.InfrastructureActionExecutionLifecyclePolicy;
import com.infraxen.cloud.actions.InfrastructureActionExecutionResult;
import com.infraxen.cloud.actions.InfrastructureActionExecutionSnapshot;
import com.infraxen.cloud.actions.InfrastructureActionExecutionStatus;
import com.infraxen.cloud.actions.InfrastructureActionLifecycleStatus;
import com.infraxen.cloud.actions.InfrastructureActionParameterSanitizer;
import com.infraxen.cloud.actions.SensitiveDataSanitizer;
import com.infraxen.cloud.dto.InfrastructureActionExecutionResponse;
import com.infraxen.cloud.entity.CloudConnection;
import com.infraxen.cloud.entity.InfrastructureActionExecution;
import com.infraxen.cloud.entity.InfrastructureActionRequest;
import com.infraxen.cloud.repository.InfrastructureActionExecutionRepository;
import com.infraxen.cloud.repository.InfrastructureActionRequestRepository;
import com.infraxen.cloud.service.InfrastructureActionExecutionPersistenceService;
import com.infraxen.common.exception.ResourceNotFoundException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.ObjectMapper;

import java.time.OffsetDateTime;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

@Service
public class InfrastructureActionExecutionPersistenceServiceImpl
        implements InfrastructureActionExecutionPersistenceService {

    private static final int MAX_IDEMPOTENCY_KEY_LEN = 128;
    private static final int MAX_VERIFICATION_STATUS_LEN = 60;
    private static final int MAX_FAILURE_CODE_LEN = 80;
    private static final int MAX_FAILURE_MESSAGE_LEN = 500;
    private static final int MAX_WORKER_ID_LEN = 128;

    private static final Set<InfrastructureActionExecutionStatus> ACTIVE_OR_UNCERTAIN_STATUSES =
            EnumSet.of(
                    InfrastructureActionExecutionStatus.QUEUED,
                    InfrastructureActionExecutionStatus.RUNNING,
                    InfrastructureActionExecutionStatus.SUCCEEDED,
                    InfrastructureActionExecutionStatus.UNKNOWN
            );

    private final InfrastructureActionExecutionRepository executionRepository;
    private final InfrastructureActionRequestRepository actionRequestRepository;
    private final InfrastructureActionExecutionLifecyclePolicy lifecyclePolicy;
    private final InfrastructureActionParameterSanitizer parameterSanitizer;
    private final ActionExecutionAuditService auditService;
    private final ObjectMapper objectMapper;

    public InfrastructureActionExecutionPersistenceServiceImpl(
            InfrastructureActionExecutionRepository executionRepository,
            InfrastructureActionRequestRepository actionRequestRepository,
            InfrastructureActionExecutionLifecyclePolicy lifecyclePolicy,
            InfrastructureActionParameterSanitizer parameterSanitizer) {
        this(executionRepository, actionRequestRepository, lifecyclePolicy, parameterSanitizer, null, new ObjectMapper());
    }

    public InfrastructureActionExecutionPersistenceServiceImpl(
            InfrastructureActionExecutionRepository executionRepository,
            InfrastructureActionRequestRepository actionRequestRepository,
            InfrastructureActionExecutionLifecyclePolicy lifecyclePolicy,
            InfrastructureActionParameterSanitizer parameterSanitizer,
            ActionExecutionAuditService auditService) {
        this(executionRepository, actionRequestRepository, lifecyclePolicy, parameterSanitizer, auditService, new ObjectMapper());
    }

    @Autowired
    public InfrastructureActionExecutionPersistenceServiceImpl(
            InfrastructureActionExecutionRepository executionRepository,
            InfrastructureActionRequestRepository actionRequestRepository,
            InfrastructureActionExecutionLifecyclePolicy lifecyclePolicy,
            InfrastructureActionParameterSanitizer parameterSanitizer,
            ActionExecutionAuditService auditService,
            ObjectMapper objectMapper) {
        this.executionRepository = executionRepository;
        this.actionRequestRepository = actionRequestRepository;
        this.lifecyclePolicy = lifecyclePolicy;
        this.parameterSanitizer = parameterSanitizer;
        this.auditService = auditService;
        this.objectMapper = objectMapper != null ? objectMapper : new ObjectMapper();
    }

    @Override
    @Transactional
    public InfrastructureActionExecutionResponse createQueuedExecution(
            UUID actorUserId,
            InfrastructureActionExecutionSnapshot snapshot,
            CloudConnection connection,
            String idempotencyKey) {

        if (actorUserId == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "actorUserId is required");
        }
        if (snapshot == null || !snapshot.matchesIntegrityDigest()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Valid execution snapshot is required");
        }
        if (connection == null
                || !snapshot.organizationId().equals(connection.getOrganizationId())
                || !snapshot.cloudConnectionId().equals(connection.getId())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Connection does not match snapshot tenant scope");
        }
        if (connection.getRegion() == null || connection.getRegion().isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Connection AWS region is required");
        }
        String cleanKey = idempotencyKey == null ? "" : idempotencyKey.trim();
        if (cleanKey.isEmpty() || cleanKey.length() > MAX_IDEMPOTENCY_KEY_LEN) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "idempotencyKey must be between 1 and " + MAX_IDEMPOTENCY_KEY_LEN + " characters"
            );
        }

        InfrastructureActionRequest request = actionRequestRepository
                .findByIdAndOrganizationIdAndCloudConnectionIdForUpdate(
                        snapshot.actionRequestId(),
                        snapshot.organizationId(),
                        snapshot.cloudConnectionId()
                )
                .orElseThrow(() -> new ResourceNotFoundException("Infrastructure action request not found"));

        if (!snapshot.actionRequestId().equals(request.getId())
                || snapshot.actionType() != request.getActionType()
                || !Objects.equals(snapshot.targetResourceId(), request.getTargetResourceId())
                || !Objects.equals(snapshot.targetExternalResourceId(), request.getTargetExternalResourceId())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Snapshot does not match persisted action request");
        }

        OffsetDateTime now = OffsetDateTime.now();
        if (request.getLifecycleStatus() != InfrastructureActionLifecycleStatus.PLANNED) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "Action request cannot be queued from lifecycleStatus " + request.getLifecycleStatus()
            );
        }
        if (request.getExpiresAt() != null && !request.getExpiresAt().isAfter(now)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Action request has expired");
        }
        if (request.isApprovalRequired()
                && request.getApprovalStatus() != InfrastructureActionApprovalStatus.APPROVED) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "Action request approval status must be APPROVED before execution"
            );
        }

        Optional<InfrastructureActionExecution> existingByKey = executionRepository
                .findByOrganizationIdAndIdempotencyKey(snapshot.organizationId(), cleanKey);
        if (existingByKey.isPresent()) {
            InfrastructureActionExecution existing = existingByKey.get();
            if (!existing.getActionRequestId().equals(snapshot.actionRequestId())
                    || !Objects.equals(existing.getCloudConnectionId(), snapshot.cloudConnectionId())
                    || !Objects.equals(existing.getSnapshotDigest(), snapshot.canonicalDigest())) {
                throw new ResponseStatusException(
                        HttpStatus.CONFLICT,
                        "Idempotency key is already bound to a different action request or snapshot"
                );
            }
            return toResponse(existing);
        }

        Optional<InfrastructureActionExecution> existingActive = executionRepository
                .findFirstByActionRequestIdAndOrganizationIdAndExecutionStatusIn(
                        snapshot.actionRequestId(),
                        snapshot.organizationId(),
                        ACTIVE_OR_UNCERTAIN_STATUSES
                );
        if (existingActive.isPresent()) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "Action request already has an active, succeeded, or uncertain execution"
            );
        }

        lifecyclePolicy.requireValidTransition(null, InfrastructureActionExecutionStatus.QUEUED);
        UUID executionId = UUID.randomUUID();
        String awsAccountId = truncate(connection.getAccountId(), 12);
        String awsRegion = truncate(connection.getRegion().trim(), 50);
        Map<String, Object> approvedParameters = snapshot.approvedParameters() != null
                ? snapshot.approvedParameters()
                : Map.of();
        String approvedParamsJson;
        try {
            approvedParamsJson = objectMapper.writeValueAsString(approvedParameters);
        } catch (RuntimeException ex) {
            throw new IllegalStateException("Failed to serialize approved execution parameters", ex);
        }

        // Conflict-safe insert: ON CONFLICT DO NOTHING enforces uk_iae_org_idempotency and
        // uk_iae_active_request atomically without raising PostgreSQL 23505 or aborting the transaction.
        int inserted = executionRepository.insertQueuedExecutionIfAbsent(
                executionId,
                snapshot.organizationId(),
                snapshot.cloudConnectionId(),
                snapshot.actionRequestId(),
                actorUserId,
                cleanKey,
                InfrastructureActionExecutionStatus.QUEUED.name(),
                0,
                snapshot.actionType().name(),
                snapshot.targetResourceId(),
                snapshot.targetExternalResourceId(),
                snapshot.targetResourceType(),
                awsAccountId,
                awsRegion,
                snapshot.snapshotVersion(),
                snapshot.canonicalDigest(),
                approvedParamsJson,
                "PENDING",
                0,
                "{}",
                now,
                now,
                now
        );

        if (inserted > 0) {
            InfrastructureActionExecution saved = executionRepository
                    .findByIdAndOrganizationId(executionId, snapshot.organizationId())
                    .orElseGet(() -> {
                        InfrastructureActionExecution fallback = new InfrastructureActionExecution();
                        fallback.setId(executionId);
                        fallback.setOrganizationId(snapshot.organizationId());
                        fallback.setCloudConnectionId(snapshot.cloudConnectionId());
                        fallback.setActionRequestId(snapshot.actionRequestId());
                        fallback.setTriggeredByUserId(actorUserId);
                        fallback.setIdempotencyKey(cleanKey);
                        fallback.setExecutionStatus(InfrastructureActionExecutionStatus.QUEUED);
                        fallback.setAttemptCount(0);
                        fallback.setActionType(snapshot.actionType());
                        fallback.setTargetResourceId(snapshot.targetResourceId());
                        fallback.setTargetExternalResourceId(snapshot.targetExternalResourceId());
                        fallback.setTargetResourceType(snapshot.targetResourceType());
                        fallback.setAwsAccountId(awsAccountId);
                        fallback.setAwsRegion(awsRegion);
                        fallback.setSnapshotVersion(snapshot.snapshotVersion());
                        fallback.setSnapshotDigest(snapshot.canonicalDigest());
                        fallback.setApprovedParametersSnapshot(approvedParameters);
                        fallback.setResultMetadata(Map.of());
                        fallback.setQueuedAt(now);
                        fallback.setCreatedAt(now);
                        fallback.setUpdatedAt(now);
                        return fallback;
                    });
            emitAudit(
                    saved.getOrganizationId(),
                    saved.getActionRequestId(),
                    saved.getId(),
                    actorUserId,
                    null,
                    InfrastructureActionAuditEventType.EXECUTION_QUEUED,
                    null,
                    InfrastructureActionExecutionStatus.QUEUED.name(),
                    Map.of(
                            "actionType", saved.getActionType().name(),
                            "targetExternalResourceId", saved.getTargetExternalResourceId()
                    ),
                    "exec:" + saved.getId() + ":QUEUED"
            );
            return toResponse(saved);
        }

        Optional<InfrastructureActionExecution> raced = executionRepository
                .findByOrganizationIdAndIdempotencyKey(snapshot.organizationId(), cleanKey);
        if (raced.isPresent()) {
            InfrastructureActionExecution existing = raced.get();
            if (existing.getActionRequestId().equals(snapshot.actionRequestId())
                    && Objects.equals(existing.getCloudConnectionId(), snapshot.cloudConnectionId())
                    && Objects.equals(existing.getSnapshotDigest(), snapshot.canonicalDigest())) {
                return toResponse(existing);
            }
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "Idempotency key is already bound to a different action request or snapshot"
            );
        }
        throw new ResponseStatusException(
                HttpStatus.CONFLICT,
                "Action request already has an active, succeeded, or uncertain execution"
        );
    }

    @Override
    @Transactional
    public InfrastructureActionExecutionResponse claimQueuedExecution(
            UUID organizationId,
            UUID cloudConnectionId,
            UUID executionId,
            String workerId,
            OffsetDateTime leaseExpiresAt) {

        if (workerId == null || workerId.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "workerId is required");
        }

        InfrastructureActionExecution entity = executionRepository
                .findByIdAndOrganizationIdAndCloudConnectionIdForUpdate(
                        executionId, organizationId, cloudConnectionId)
                .orElseThrow(() -> new ResourceNotFoundException("Infrastructure action execution not found"));

        if (!lifecyclePolicy.canTransition(
                entity.getExecutionStatus(),
                InfrastructureActionExecutionStatus.RUNNING)) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "Execution cannot transition from " + entity.getExecutionStatus() + " to RUNNING"
            );
        }

        InfrastructureActionExecutionStatus previous = entity.getExecutionStatus();
        OffsetDateTime now = OffsetDateTime.now();
        entity.setExecutionStatus(InfrastructureActionExecutionStatus.RUNNING);
        entity.setAttemptCount(entity.getAttemptCount() + 1);
        entity.setWorkerId(truncate(workerId.trim(), MAX_WORKER_ID_LEN));
        entity.setLeaseExpiresAt(leaseExpiresAt);
        if (entity.getStartedAt() == null) {
            entity.setStartedAt(now);
        }
        entity.setUpdatedAt(now);

        InfrastructureActionExecution saved = executionRepository.save(entity);
        emitAudit(
                saved.getOrganizationId(),
                saved.getActionRequestId(),
                saved.getId(),
                null,
                "SYSTEM_WORKER",
                InfrastructureActionAuditEventType.EXECUTION_STARTED,
                previous.name(),
                InfrastructureActionExecutionStatus.RUNNING.name(),
                Map.of(
                        "attemptCount", saved.getAttemptCount(),
                        "workerId", saved.getWorkerId() != null ? saved.getWorkerId() : "worker"
                ),
                "exec:" + saved.getId() + ":STARTED:attempt-" + saved.getAttemptCount()
        );
        return toResponse(saved);
    }

    @Override
    @Transactional
    public InfrastructureActionExecutionResponse recordExecutionOutcome(
            UUID organizationId,
            UUID cloudConnectionId,
            UUID executionId,
            InfrastructureActionExecutionResult result) {

        if (result == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Execution result is required");
        }

        InfrastructureActionExecution entity = executionRepository
                .findByIdAndOrganizationIdAndCloudConnectionIdForUpdate(
                        executionId, organizationId, cloudConnectionId)
                .orElseThrow(() -> new ResourceNotFoundException("Infrastructure action execution not found"));

        if (entity.getExecutionStatus() != InfrastructureActionExecutionStatus.RUNNING) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "Worker outcome can only be recorded from RUNNING state; current status is "
                            + entity.getExecutionStatus()
            );
        }
        if (!lifecyclePolicy.canTransition(entity.getExecutionStatus(), result.outcomeStatus())) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "Invalid execution transition from " + entity.getExecutionStatus() + " to " + result.outcomeStatus()
            );
        }

        InfrastructureActionExecutionStatus previous = entity.getExecutionStatus();
        OffsetDateTime now = OffsetDateTime.now();
        entity.setExecutionStatus(result.outcomeStatus());
        entity.setVerificationStatus(truncate(result.verificationStatus(), MAX_VERIFICATION_STATUS_LEN));
        entity.setFailureCode(truncate(result.failureCode(), MAX_FAILURE_CODE_LEN));
        entity.setFailureMessage(sanitizeFailureMessage(result.failureMessage()));
        entity.setResultMetadata(parameterSanitizer.sanitizeAuditDetails(result.sanitizedResultMetadata()));
        entity.setWorkerId(null);
        entity.setLeaseExpiresAt(null);
        if (result.outcomeStatus().isTerminal()) {
            entity.setCompletedAt(now);
        }
        entity.setUpdatedAt(now);

        InfrastructureActionExecution saved = executionRepository.save(entity);
        Map<String, Object> outcomeDetails = new LinkedHashMap<>();
        outcomeDetails.put("attemptCount", saved.getAttemptCount());
        if (saved.getVerificationStatus() != null) {
            outcomeDetails.put("verificationStatus", saved.getVerificationStatus());
        }
        if (saved.getFailureCode() != null) {
            outcomeDetails.put("failureCode", saved.getFailureCode());
        }
        emitAudit(
                saved.getOrganizationId(),
                saved.getActionRequestId(),
                saved.getId(),
                null,
                "SYSTEM_WORKER",
                mapOutcomeAuditType(result.outcomeStatus()),
                previous.name(),
                result.outcomeStatus().name(),
                outcomeDetails,
                "exec:" + saved.getId() + ":OUTCOME:" + result.outcomeStatus().name() + ":attempt-" + saved.getAttemptCount()
        );
        return toResponse(saved);
    }

    @Override
    @Transactional
    public InfrastructureActionExecutionResponse cancelQueuedExecution(
            UUID actorUserId,
            UUID organizationId,
            UUID cloudConnectionId,
            UUID executionId,
            String reason) {

        UUID actionRequestId = executionRepository
                .findActionRequestIdByIdAndOrganizationIdAndCloudConnectionId(
                        executionId, organizationId, cloudConnectionId)
                .orElseThrow(() -> new ResourceNotFoundException("Infrastructure action execution not found"));

        // Canonical lock order: Request -> Execution
        actionRequestRepository
                .findByIdAndOrganizationIdAndCloudConnectionIdForUpdate(
                        actionRequestId, organizationId, cloudConnectionId)
                .orElseThrow(() -> new ResourceNotFoundException("Infrastructure action request not found"));

        InfrastructureActionExecution entity = executionRepository
                .findByIdAndOrganizationIdAndCloudConnectionIdForUpdate(
                        executionId, organizationId, cloudConnectionId)
                .orElseThrow(() -> new ResourceNotFoundException("Infrastructure action execution not found"));

        if (entity.getExecutionStatus() != InfrastructureActionExecutionStatus.QUEUED
                || !lifecyclePolicy.canTransition(
                        entity.getExecutionStatus(),
                        InfrastructureActionExecutionStatus.CANCELLED)) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "Only QUEUED executions can be cancelled; current status is " + entity.getExecutionStatus()
            );
        }

        OffsetDateTime now = OffsetDateTime.now();
        String safeReason = (reason == null || reason.isBlank())
                ? "Cancelled before worker claim."
                : sanitizeFailureMessage(reason);

        entity.setExecutionStatus(InfrastructureActionExecutionStatus.CANCELLED);
        entity.setVerificationStatus("CANCELLED");
        entity.setFailureCode("EXECUTION_CANCELLED");
        entity.setFailureMessage(safeReason);
        entity.setWorkerId(null);
        entity.setLeaseExpiresAt(null);
        entity.setCompletedAt(now);
        entity.setUpdatedAt(now);

        InfrastructureActionExecution saved = executionRepository.save(entity);
        emitAudit(
                saved.getOrganizationId(),
                saved.getActionRequestId(),
                saved.getId(),
                actorUserId,
                actorUserId == null ? "SYSTEM_WORKER" : null,
                InfrastructureActionAuditEventType.EXECUTION_CANCELLED,
                InfrastructureActionExecutionStatus.QUEUED.name(),
                InfrastructureActionExecutionStatus.CANCELLED.name(),
                Map.of("reason", safeReason),
                "exec:" + saved.getId() + ":CANCELLED"
        );
        return toResponse(saved);
    }

    @Override
    @Transactional(readOnly = true)
    public InfrastructureActionExecutionResponse getExecution(
            UUID organizationId,
            UUID cloudConnectionId,
            UUID executionId) {

        InfrastructureActionExecution entity = executionRepository
                .findByIdAndOrganizationIdAndCloudConnectionId(executionId, organizationId, cloudConnectionId)
                .orElseThrow(() -> new ResourceNotFoundException("Infrastructure action execution not found"));
        return toResponse(entity);
    }

    private InfrastructureActionExecutionResponse toResponse(InfrastructureActionExecution entity) {
        return new InfrastructureActionExecutionResponse(
                entity.getId(),
                entity.getOrganizationId(),
                entity.getCloudConnectionId(),
                entity.getActionRequestId(),
                entity.getTriggeredByUserId(),
                entity.getIdempotencyKey(),
                entity.getActionType(),
                entity.getTargetResourceId(),
                entity.getTargetExternalResourceId(),
                entity.getTargetResourceType(),
                entity.getExecutionStatus(),
                entity.getAttemptCount(),
                entity.getVerificationStatus(),
                entity.getFailureCode(),
                entity.getFailureMessage(),
                entity.getResultMetadata() == null ? Map.of() : Map.copyOf(entity.getResultMetadata()),
                entity.getQueuedAt(),
                entity.getStartedAt(),
                entity.getCompletedAt(),
                entity.getCreatedAt(),
                entity.getUpdatedAt()
        );
    }

    private void emitAudit(
            UUID organizationId,
            UUID actionRequestId,
            UUID executionId,
            UUID actorUserId,
            String systemActor,
            InfrastructureActionAuditEventType eventType,
            String previousState,
            String newState,
            Map<String, Object> details,
            String dedupKey) {
        if (auditService == null) {
            return;
        }
        auditService.recordExecutionEvent(
                organizationId,
                actionRequestId,
                executionId,
                actorUserId,
                systemActor,
                eventType,
                previousState,
                newState,
                details,
                dedupKey
        );
    }

    private InfrastructureActionAuditEventType mapOutcomeAuditType(InfrastructureActionExecutionStatus status) {
        return switch (status) {
            case SUCCEEDED -> InfrastructureActionAuditEventType.EXECUTION_SUCCEEDED;
            case FAILED -> InfrastructureActionAuditEventType.EXECUTION_FAILED;
            case TIMED_OUT -> InfrastructureActionAuditEventType.EXECUTION_TIMED_OUT;
            case UNKNOWN -> InfrastructureActionAuditEventType.EXECUTION_UNKNOWN;
            case CANCELLED -> InfrastructureActionAuditEventType.EXECUTION_CANCELLED;
            default -> InfrastructureActionAuditEventType.EXECUTION_FAILED;
        };
    }

    private String sanitizeFailureMessage(String message) {
        return SensitiveDataSanitizer.sanitizeText(message, MAX_FAILURE_MESSAGE_LEN);
    }

    private String truncate(String value, int maxLen) {
        if (value == null) {
            return null;
        }
        return value.length() <= maxLen ? value : value.substring(0, maxLen);
    }
}
