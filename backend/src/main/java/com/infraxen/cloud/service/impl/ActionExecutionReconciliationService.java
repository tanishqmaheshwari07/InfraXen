package com.infraxen.cloud.service.impl;

import com.infraxen.cloud.actions.AwsExecutionOutcomeVerifier;
import com.infraxen.cloud.actions.InfrastructureActionAuditEventType;
import com.infraxen.cloud.actions.InfrastructureActionExecutionLifecyclePolicy;
import com.infraxen.cloud.actions.InfrastructureActionExecutionSnapshot;
import com.infraxen.cloud.actions.InfrastructureActionExecutionStatus;
import com.infraxen.cloud.actions.InfrastructureActionParameterSanitizer;
import com.infraxen.cloud.actions.ReconciliationEvidence;
import com.infraxen.cloud.actions.ReconciliationEvidence.ReconciliationOutcome;
import com.infraxen.cloud.actions.TrustedAwsReconciliationEvidence;
import com.infraxen.cloud.dto.InfrastructureActionAuditEventResponse;
import com.infraxen.cloud.dto.InfrastructureActionExecutionResponse;
import com.infraxen.cloud.dto.PagedResponse;
import com.infraxen.cloud.entity.CloudConnection;
import com.infraxen.cloud.entity.InfrastructureActionAuditEvent;
import com.infraxen.cloud.entity.InfrastructureActionExecution;
import com.infraxen.cloud.entity.InfrastructureActionRequest;
import com.infraxen.cloud.repository.CloudConnectionRepository;
import com.infraxen.cloud.repository.InfrastructureActionAuditEventRepository;
import com.infraxen.cloud.repository.InfrastructureActionExecutionRepository;
import com.infraxen.cloud.repository.InfrastructureActionRequestRepository;
import com.infraxen.common.exception.ResourceNotFoundException;
import com.infraxen.organization.entity.OrganizationRole;
import com.infraxen.organization.service.OrganizationAuthorizationService;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * Controlled, non-executing reconciliation and read-only audit retrieval service for
 * {@link InfrastructureActionExecution} records. Never invokes an executor or
 * re-dispatches an {@code UNKNOWN} execution.
 */
@Service
@RequiredArgsConstructor
public class ActionExecutionReconciliationService {

    private static final Logger log = LoggerFactory.getLogger(ActionExecutionReconciliationService.class);
    private static final int MAX_AUDIT_PAGE_SIZE = 100;

    private final OrganizationAuthorizationService authorizationService;
    private final InfrastructureActionExecutionRepository executionRepository;
    private final InfrastructureActionRequestRepository actionRequestRepository;
    private final CloudConnectionRepository cloudConnectionRepository;
    private final InfrastructureActionAuditEventRepository auditEventRepository;
    private final InfrastructureActionExecutionLifecyclePolicy lifecyclePolicy;
    private final InfrastructureActionParameterSanitizer parameterSanitizer;
    private final ActionExecutionAuditService auditService;
    private final AwsExecutionOutcomeVerifier outcomeVerifier;
    private final PlatformTransactionManager transactionManager;

    /**
     * Reconciles an {@code UNKNOWN} execution exclusively via trusted server-side,
     * read-only AWS verification ({@link AwsExecutionOutcomeVerifier}).
     * <p>
     * Uses two short transactions so {@code EXECUTION_RECONCILIATION_STARTED} is durably
     * committed and DB locks are released before the external AWS {@code DescribeInstances}
     * network call, and the terminal state + audit event are committed atomically afterwards.
     */
    public InfrastructureActionExecutionResponse reconcileUnknownExecutionWithAwsVerification(
            UUID actorUserId,
            UUID organizationId,
            UUID cloudConnectionId,
            UUID executionId) {

        UUID verificationAttemptId = UUID.randomUUID();
        TransactionTemplate txTemplate = new TransactionTemplate(transactionManager);
        txTemplate.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);

        // TX 1: Validate context, durably commit STARTED audit event, release DB locks before AWS call
        VerifiedContext initialCtx = txTemplate.execute(status -> {
            VerifiedContext ctx = loadAndValidateUnknownContext(
                    actorUserId,
                    organizationId,
                    cloudConnectionId,
                    executionId);

            Map<String, Object> startedDetails = new LinkedHashMap<>();
            startedDetails.put("organizationId", organizationId.toString());
            startedDetails.put("cloudConnectionId", cloudConnectionId.toString());
            startedDetails.put("actionType", ctx.execution().getActionType() != null
                    ? ctx.execution().getActionType().name()
                    : null);
            startedDetails.put("verificationAttemptId", verificationAttemptId.toString());

            String startedDedupKey = "exec:" + executionId + ":RECON_START:" + verificationAttemptId;
            auditService.recordExecutionEvent(
                    organizationId,
                    ctx.request().getId(),
                    executionId,
                    actorUserId,
                    null,
                    InfrastructureActionAuditEventType.EXECUTION_RECONCILIATION_STARTED,
                    InfrastructureActionExecutionStatus.UNKNOWN.name(),
                    InfrastructureActionExecutionStatus.UNKNOWN.name(),
                    startedDetails,
                    startedDedupKey
            );

            log.info(
                    "Reconciliation AWS verification started executionId={} organizationId={} connectionId={} attemptId={} actorUserId={}",
                    executionId,
                    organizationId,
                    cloudConnectionId,
                    verificationAttemptId,
                    actorUserId);
            return ctx;
        });

        if (initialCtx == null) {
            throw new IllegalStateException("Failed to initialize reconciliation verification context");
        }

        // External read-only AWS verification outside any DB transaction or lock
        TrustedAwsReconciliationEvidence verified = outcomeVerifier.verifyStartEc2Outcome(
                initialCtx.execution(),
                initialCtx.request(),
                initialCtx.connection(),
                initialCtx.snapshot());

        // TX 2: Re-acquire Request -> Execution locks, re-verify UNKNOWN, persist outcome + audit atomically
        return txTemplate.execute(status -> {
            VerifiedContext ctx = loadAndValidateUnknownContext(
                    actorUserId,
                    organizationId,
                    cloudConnectionId,
                    executionId);

            if (verified == null
                    || verified.outcome() != ReconciliationOutcome.CONFIRMED_SUCCEEDED
                    || !verified.matchesTarget(ctx.execution(), ctx.connection(), ctx.snapshot())) {
                Map<String, Object> failDetails = new LinkedHashMap<>();
                failDetails.put("preservedUnknown", true);
                failDetails.put("verificationAttemptId", verificationAttemptId.toString());
                if (verified != null) {
                    failDetails.put("outcome", verified.outcome() != null
                            ? verified.outcome().name()
                            : ReconciliationOutcome.STILL_UNCERTAIN.name());
                    if (verified.failureCode() != null) {
                        failDetails.put("failureCode", truncate(verified.failureCode(), 80));
                    }
                    if (verified.observedEc2State() != null) {
                        failDetails.put("observedEc2State", truncate(verified.observedEc2State(), 80));
                    }
                    if (verified.verificationSource() != null) {
                        failDetails.put("verificationSource", truncate(verified.verificationSource(), 120));
                    }
                    if (verified.verifiedAt() != null) {
                        failDetails.put("verifiedAt", verified.verifiedAt().toString());
                    }
                    if (verified.awsRequestId() != null) {
                        failDetails.put("awsRequestId", truncate(verified.awsRequestId(), 120));
                    }
                } else {
                    failDetails.put("outcome", ReconciliationOutcome.STILL_UNCERTAIN.name());
                    failDetails.put("failureCode", "NULL_VERIFICATION_RESULT");
                }

                String failDedupKey = "exec:" + executionId + ":RECON_FAIL:" + verificationAttemptId;
                auditService.recordExecutionEvent(
                        organizationId,
                        ctx.request().getId(),
                        executionId,
                        actorUserId,
                        null,
                        InfrastructureActionAuditEventType.EXECUTION_RECONCILIATION_FAILED,
                        InfrastructureActionExecutionStatus.UNKNOWN.name(),
                        InfrastructureActionExecutionStatus.UNKNOWN.name(),
                        failDetails,
                        failDedupKey
                );
                return toResponse(ctx.execution());
            }

            InfrastructureActionExecutionStatus targetStatus = InfrastructureActionExecutionStatus.SUCCEEDED;
            if (!lifecyclePolicy.canReconcile(ctx.execution().getExecutionStatus(), targetStatus)) {
                throw new ResponseStatusException(
                        HttpStatus.CONFLICT,
                        "Invalid reconciliation transition from " + ctx.execution().getExecutionStatus() + " to " + targetStatus
                );
            }

            Map<String, Object> mergedMetadata = new LinkedHashMap<>();
            if (ctx.execution().getResultMetadata() != null) {
                mergedMetadata.putAll(ctx.execution().getResultMetadata());
            }
            mergedMetadata.put("reconciled", true);
            mergedMetadata.put("reconciliationOutcome", verified.outcome().name());
            mergedMetadata.put("verificationAttemptId", verificationAttemptId.toString());
            mergedMetadata.put("verificationSource", truncate(verified.verificationSource(), 120));
            mergedMetadata.put("observedEc2State", truncate(verified.observedEc2State(), 80));
            mergedMetadata.put("verifiedAt", verified.verifiedAt().toString());
            mergedMetadata.put("awsAccountId", verified.awsAccountId());
            mergedMetadata.put("awsRegion", verified.awsRegion());
            mergedMetadata.put("targetInstanceId", verified.targetInstanceId());
            mergedMetadata.put("verifiedSnapshotDigest", verified.verifiedSnapshotDigest());
            if (verified.awsRequestId() != null && !verified.awsRequestId().isBlank()) {
                mergedMetadata.put("awsRequestId", truncate(verified.awsRequestId(), 120));
            }

            OffsetDateTime completedAt = OffsetDateTime.now();
            ctx.execution().setExecutionStatus(targetStatus);
            ctx.execution().setVerificationStatus("RECONCILED_SUCCEEDED");
            ctx.execution().setFailureCode(null);
            ctx.execution().setFailureMessage(null);
            ctx.execution().setResultMetadata(parameterSanitizer.sanitizeAuditDetails(mergedMetadata));
            ctx.execution().setCompletedAt(completedAt);
            ctx.execution().setUpdatedAt(completedAt);

            InfrastructureActionExecution saved = executionRepository.save(ctx.execution());

            Map<String, Object> auditDetails = new LinkedHashMap<>();
            auditDetails.put("verificationAttemptId", verificationAttemptId.toString());
            auditDetails.put("verificationSource", truncate(verified.verificationSource(), 120));
            auditDetails.put("observedEc2State", truncate(verified.observedEc2State(), 80));
            auditDetails.put("verifiedAt", verified.verifiedAt().toString());
            auditDetails.put("awsAccountId", verified.awsAccountId());
            auditDetails.put("awsRegion", verified.awsRegion());
            auditDetails.put("targetInstanceId", verified.targetInstanceId());
            auditDetails.put("verifiedSnapshotDigest", verified.verifiedSnapshotDigest());
            if (verified.awsRequestId() != null && !verified.awsRequestId().isBlank()) {
                auditDetails.put("awsRequestId", truncate(verified.awsRequestId(), 120));
            }

            auditService.recordExecutionEvent(
                    organizationId,
                    ctx.request().getId(),
                    executionId,
                    actorUserId,
                    null,
                    InfrastructureActionAuditEventType.EXECUTION_RECONCILIATION_COMPLETED,
                    InfrastructureActionExecutionStatus.UNKNOWN.name(),
                    targetStatus.name(),
                    auditDetails,
                    "exec:" + executionId + ":RECONCILED"
            );

            return toResponse(saved);
        });
    }

    /**
     * Manual / caller-supplied {@link ReconciliationEvidence} can be recorded for investigation,
     * but can NEVER transition an {@code UNKNOWN} execution to {@code SUCCEEDED} or {@code FAILED}.
     */
    @Transactional
    public InfrastructureActionExecutionResponse reconcileUnknownExecution(
            UUID actorUserId,
            UUID organizationId,
            UUID cloudConnectionId,
            UUID executionId,
            ReconciliationEvidence evidence) {

        VerifiedContext ctx = loadAndValidateUnknownContext(
                actorUserId,
                organizationId,
                cloudConnectionId,
                executionId);

        Map<String, Object> failDetails = new LinkedHashMap<>();
        failDetails.put("outcome", ReconciliationOutcome.INVALID_OR_INSUFFICIENT.name());
        failDetails.put("preservedUnknown", true);
        failDetails.put("manualEvidenceRejected", true);
        failDetails.put("requiresTrustedAwsVerification", true);
        if (evidence != null && evidence.evidenceSource() != null && !evidence.evidenceSource().isBlank()) {
            String safeSource = com.infraxen.cloud.actions.SensitiveDataSanitizer.sanitizeText(evidence.evidenceSource(), 120);
            if (safeSource != null) {
                failDetails.put("evidenceSource", safeSource);
            }
        }
        if (evidence != null && evidence.observedTargetState() != null && !evidence.observedTargetState().isBlank()) {
            String safeState = com.infraxen.cloud.actions.SensitiveDataSanitizer.sanitizeText(evidence.observedTargetState(), 80);
            if (safeState != null) {
                failDetails.put("observedTargetState", safeState);
            }
        }

        auditService.recordExecutionEvent(
                organizationId,
                ctx.request().getId(),
                executionId,
                actorUserId,
                null,
                InfrastructureActionAuditEventType.EXECUTION_RECONCILIATION_FAILED,
                InfrastructureActionExecutionStatus.UNKNOWN.name(),
                InfrastructureActionExecutionStatus.UNKNOWN.name(),
                failDetails,
                null
        );
        return toResponse(ctx.execution());
    }

    private VerifiedContext loadAndValidateUnknownContext(
            UUID actorUserId,
            UUID organizationId,
            UUID cloudConnectionId,
            UUID executionId) {

        authorizationService.requireRole(actorUserId, organizationId, OrganizationRole.ADMIN);

        UUID actionRequestId = executionRepository
                .findActionRequestIdByIdAndOrganizationIdAndCloudConnectionId(
                        executionId, organizationId, cloudConnectionId)
                .orElseThrow(() -> new ResourceNotFoundException("Infrastructure action execution not found"));

        // Canonical lock order: Request -> Execution
        InfrastructureActionRequest request = actionRequestRepository
                .findByIdAndOrganizationIdAndCloudConnectionIdForUpdate(
                        actionRequestId, organizationId, cloudConnectionId)
                .orElseThrow(() -> new ResourceNotFoundException("Infrastructure action request not found"));

        if (request.getMinimumExecutorRole() != null) {
            authorizationService.requireRole(actorUserId, organizationId, request.getMinimumExecutorRole());
        }

        InfrastructureActionExecution execution = executionRepository
                .findByIdAndOrganizationIdAndCloudConnectionIdForUpdate(
                        executionId, organizationId, cloudConnectionId)
                .orElseThrow(() -> new ResourceNotFoundException("Infrastructure action execution not found"));

        if (execution.getExecutionStatus() != InfrastructureActionExecutionStatus.UNKNOWN) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "Only UNKNOWN executions can be reconciled; current status is " + execution.getExecutionStatus()
            );
        }

        CloudConnection connection = cloudConnectionRepository
                .findByIdAndOrganizationId(cloudConnectionId, organizationId)
                .orElseThrow(() -> new ResourceNotFoundException("Cloud connection not found"));

        if (!Objects.equals(connection.getRegion(), execution.getAwsRegion())
                || (execution.getAwsAccountId() != null
                && !Objects.equals(connection.getAccountId(), execution.getAwsAccountId()))) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "Cloud connection account or region does not match execution snapshot"
            );
        }

        InfrastructureActionExecutionSnapshot snapshot = new InfrastructureActionExecutionSnapshot(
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
        if (!snapshot.matchesIntegrityDigest()) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "Execution snapshot failed integrity verification"
            );
        }

        return new VerifiedContext(request, execution, connection, snapshot);
    }

    private record VerifiedContext(
            InfrastructureActionRequest request,
            InfrastructureActionExecution execution,
            CloudConnection connection,
            InfrastructureActionExecutionSnapshot snapshot
    ) {
    }

    @Transactional(readOnly = true)
    public InfrastructureActionExecutionResponse getExecution(
            UUID userId,
            UUID organizationId,
            UUID cloudConnectionId,
            UUID executionId) {

        authorizationService.requireMembership(userId, organizationId);
        InfrastructureActionExecution execution = executionRepository
                .findByIdAndOrganizationIdAndCloudConnectionId(executionId, organizationId, cloudConnectionId)
                .orElseThrow(() -> new ResourceNotFoundException("Infrastructure action execution not found"));
        return toResponse(execution);
    }

    @Transactional(readOnly = true)
    public PagedResponse<InfrastructureActionAuditEventResponse> getExecutionAuditEvents(
            UUID userId,
            UUID organizationId,
            UUID cloudConnectionId,
            UUID executionId,
            int page,
            int size) {

        authorizationService.requireMembership(userId, organizationId);
        InfrastructureActionExecution execution = executionRepository
                .findByIdAndOrganizationIdAndCloudConnectionId(executionId, organizationId, cloudConnectionId)
                .orElseThrow(() -> new ResourceNotFoundException("Infrastructure action execution not found"));

        int safePage = Math.max(0, page);
        int safeSize = Math.max(1, Math.min(MAX_AUDIT_PAGE_SIZE, size));

        Page<InfrastructureActionAuditEvent> events = auditEventRepository
                .findAllByOrganizationIdAndExecutionIdOrderByCreatedAtAsc(
                        organizationId,
                        execution.getId(),
                        PageRequest.of(safePage, safeSize)
                );

        return PagedResponse.fromPage(events, e -> new InfrastructureActionAuditEventResponse(
                e.getId(),
                e.getOrganizationId(),
                e.getActionRequestId(),
                e.getActorUserId(),
                e.getEventType(),
                e.getPreviousState(),
                e.getNewState(),
                e.getEventDetails() == null ? Map.of() : Map.copyOf(e.getEventDetails()),
                e.getCreatedAt()
        ));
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

    private String truncate(String value, int maxLen) {
        if (value == null) {
            return null;
        }
        return value.length() <= maxLen ? value : value.substring(0, maxLen);
    }
}
