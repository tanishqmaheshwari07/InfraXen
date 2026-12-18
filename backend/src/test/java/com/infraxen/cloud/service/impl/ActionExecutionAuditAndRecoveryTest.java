package com.infraxen.cloud.service.impl;

import com.infraxen.cloud.actions.ActionExecutionRecoveryProperties;
import com.infraxen.cloud.actions.AwsActionExecutionProperties;
import com.infraxen.cloud.actions.AwsExecutionCredentialProvider;
import com.infraxen.cloud.actions.AwsExecutionOutcomeVerifier;
import com.infraxen.cloud.actions.InfrastructureActionApprovalStatus;
import com.infraxen.cloud.actions.InfrastructureActionAuditEventType;
import com.infraxen.cloud.actions.InfrastructureActionExecutionLifecyclePolicy;
import com.infraxen.cloud.actions.InfrastructureActionExecutionProperties;
import com.infraxen.cloud.actions.InfrastructureActionExecutionSnapshot;
import com.infraxen.cloud.actions.InfrastructureActionExecutionStatus;
import com.infraxen.cloud.actions.InfrastructureActionLifecycleStatus;
import com.infraxen.cloud.actions.InfrastructureActionParameterSanitizer;
import com.infraxen.cloud.actions.InfrastructureActionRegistry;
import com.infraxen.cloud.actions.InfrastructureActionStatus;
import com.infraxen.cloud.actions.InfrastructureActionType;
import com.infraxen.cloud.actions.ReconciliationEvidence;
import com.infraxen.cloud.actions.ReconciliationEvidence.ReconciliationOutcome;
import com.infraxen.cloud.actions.TrustedAwsReconciliationEvidence;
import com.infraxen.cloud.entity.CloudConnection;
import com.infraxen.cloud.entity.InfrastructureActionAuditEvent;
import com.infraxen.cloud.entity.InfrastructureActionExecution;
import com.infraxen.cloud.entity.InfrastructureActionRequest;
import com.infraxen.cloud.messaging.ActionExecutionDispatchService;
import com.infraxen.cloud.messaging.ActionExecutionRecoveryScheduler;
import com.infraxen.cloud.messaging.ActionExecutionWorkerService;
import com.infraxen.cloud.repository.CloudConnectionRepository;
import com.infraxen.cloud.repository.InfrastructureActionAuditEventRepository;
import com.infraxen.cloud.repository.InfrastructureActionExecutionRepository;
import com.infraxen.cloud.repository.InfrastructureActionRequestRepository;
import com.infraxen.common.exception.ResourceNotFoundException;
import com.infraxen.organization.entity.OrganizationRole;
import com.infraxen.organization.security.OrganizationContext;
import com.infraxen.organization.service.OrganizationAuthorizationService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.mockito.MockedStatic;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.web.server.ResponseStatusException;
import software.amazon.awssdk.auth.credentials.AwsSessionCredentials;
import software.amazon.awssdk.services.ec2.Ec2Client;
import software.amazon.awssdk.services.ec2.Ec2ClientBuilder;
import software.amazon.awssdk.services.ec2.model.DescribeInstancesRequest;
import software.amazon.awssdk.services.ec2.model.DescribeInstancesResponse;
import software.amazon.awssdk.services.ec2.model.Instance;
import software.amazon.awssdk.services.ec2.model.InstanceState;
import software.amazon.awssdk.services.ec2.model.InstanceStateName;
import software.amazon.awssdk.services.ec2.model.Reservation;

import java.time.OffsetDateTime;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class ActionExecutionAuditAndRecoveryTest {

    private InfrastructureActionAuditEventRepository auditRepo;
    private InfrastructureActionExecutionRepository executionRepo;
    private InfrastructureActionRequestRepository requestRepo;
    private CloudConnectionRepository connectionRepo;
    private OrganizationAuthorizationService authService;
    private ActionExecutionAuditService auditService;
    private AwsExecutionOutcomeVerifier outcomeVerifier;
    private ActionExecutionReconciliationService reconciliationService;

    private final InfrastructureActionParameterSanitizer sanitizer = new InfrastructureActionParameterSanitizer();
    private final InfrastructureActionRegistry registry = new InfrastructureActionRegistry();

    private UUID orgId;
    private UUID connId;
    private UUID reqId;
    private UUID execId;
    private UUID resId;
    private UUID requesterId;
    private UUID approverId;
    private OffsetDateTime now;

    @BeforeEach
    void setUp() {
        auditRepo = mock(InfrastructureActionAuditEventRepository.class);
        executionRepo = mock(InfrastructureActionExecutionRepository.class);
        requestRepo = mock(InfrastructureActionRequestRepository.class);
        connectionRepo = mock(CloudConnectionRepository.class);
        authService = mock(OrganizationAuthorizationService.class);
        auditService = new ActionExecutionAuditService(auditRepo, sanitizer);
        outcomeVerifier = mock(AwsExecutionOutcomeVerifier.class);
        PlatformTransactionManager txManager = mock(PlatformTransactionManager.class);
        doReturn(new SimpleTransactionStatus()).when(txManager).getTransaction(any());
        reconciliationService = new ActionExecutionReconciliationService(
                authService,
                executionRepo,
                requestRepo,
                connectionRepo,
                auditRepo,
                new InfrastructureActionExecutionLifecyclePolicy(),
                sanitizer,
                auditService,
                outcomeVerifier,
                txManager
        );

        orgId = UUID.randomUUID();
        connId = UUID.randomUUID();
        reqId = UUID.randomUUID();
        execId = UUID.randomUUID();
        resId = UUID.randomUUID();
        requesterId = UUID.randomUUID();
        approverId = UUID.randomUUID();
        now = OffsetDateTime.now();
    }

    @Test
    void auditService_deduplicatesAndSanitizesSystemAndUserEvents() {
        when(auditRepo.existsByOrganizationIdAndDedupKey(orgId, "exec:1:STARTED")).thenReturn(false).thenReturn(true);
        when(auditRepo.insertForOrganizationIdIgnoreDuplicate(
                any(), eq(orgId), eq(reqId), eq(execId), eq("exec:1:STARTED"),
                any(), eq(InfrastructureActionAuditEventType.EXECUTION_STARTED.name()),
                any(), any(), any(), any()
        )).thenReturn(1);

        assertTrue(auditService.recordExecutionEvent(
                orgId, reqId, execId, null, "SYSTEM_WORKER",
                InfrastructureActionAuditEventType.EXECUTION_STARTED,
                "QUEUED", "RUNNING",
                Map.of("secret", "should-redact", "attemptCount", 1),
                "exec:1:STARTED"
        ));
        verify(auditRepo).insertForOrganizationIdIgnoreDuplicate(
                any(),
                eq(orgId),
                eq(reqId),
                eq(execId),
                eq("exec:1:STARTED"),
                eq(null),
                eq(InfrastructureActionAuditEventType.EXECUTION_STARTED.name()),
                eq("QUEUED"),
                eq("RUNNING"),
                org.mockito.ArgumentMatchers.argThat(json ->
                        json.contains("\"actorType\":\"SYSTEM_WORKER\"")
                                && json.contains("\"secret\":\"[REDACTED]\"")
                                && !json.contains("executionSupported")
                ),
                any()
        );

        // Duplicate dedupKey is skipped
        assertFalse(auditService.recordExecutionEvent(
                orgId, reqId, execId, null, "SYSTEM_WORKER",
                InfrastructureActionAuditEventType.EXECUTION_STARTED,
                "QUEUED", "RUNNING",
                Map.of("attemptCount", 1),
                "exec:1:STARTED"
        ));
        verify(auditRepo, org.mockito.Mockito.times(1)).insertForOrganizationIdIgnoreDuplicate(
                any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    void reconciliation_preservesUnknownWithoutEvidenceAndTransitionsWithReliableEvidence() {
        InfrastructureActionExecution unknownExec = unknownExecution();
        InfrastructureActionRequest req = approvedRequest();
        CloudConnection conn = activeAwsConnection();

        when(authService.requireRole(approverId, orgId, OrganizationRole.ADMIN))
                .thenReturn(new OrganizationContext(orgId, approverId, OrganizationRole.ADMIN));
        when(executionRepo.findActionRequestIdByIdAndOrganizationIdAndCloudConnectionId(execId, orgId, connId))
                .thenReturn(Optional.of(reqId));
        when(requestRepo.findByIdAndOrganizationIdAndCloudConnectionIdForUpdate(reqId, orgId, connId))
                .thenReturn(Optional.of(req));
        when(executionRepo.findByIdAndOrganizationIdAndCloudConnectionIdForUpdate(execId, orgId, connId))
                .thenReturn(Optional.of(unknownExec));
        when(connectionRepo.findByIdAndOrganizationId(connId, orgId))
                .thenReturn(Optional.of(conn));
        when(executionRepo.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(auditRepo.insertForOrganizationIdIgnoreDuplicate(
                any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any()
        )).thenReturn(1);

        // 1. Caller-supplied manual/fabricated evidence NEVER transitions UNKNOWN -> SUCCEEDED or FAILED
        var manualSucceeded = reconciliationService.reconcileUnknownExecution(
                approverId, orgId, connId, execId,
                new ReconciliationEvidence(ReconciliationOutcome.CONFIRMED_SUCCEEDED, "MANUAL_AWS_CONSOLE", "running", "Manual claim", now.minusSeconds(30), Map.of())
        );
        assertEquals(InfrastructureActionExecutionStatus.UNKNOWN, manualSucceeded.executionStatus());

        var manualFailed = reconciliationService.reconcileUnknownExecution(
                approverId, orgId, connId, execId,
                new ReconciliationEvidence(ReconciliationOutcome.CONFIRMED_FAILED, "MANUAL_AWS_CONSOLE", "stopped", "Manual fail claim", now.minusSeconds(30), Map.of())
        );
        assertEquals(InfrastructureActionExecutionStatus.UNKNOWN, manualFailed.executionStatus());

        // 2. Inconclusive AWS verification preserves UNKNOWN
        TrustedAwsReconciliationEvidence inconclusiveEvidence =
                verifiedEvidenceFromVerifier(unknownExec, req, conn, InstanceStateName.STOPPED);
        when(outcomeVerifier.verifyStartEc2Outcome(any(), any(), any(), any())).thenReturn(inconclusiveEvidence);
        var inconclusive = reconciliationService.reconcileUnknownExecutionWithAwsVerification(
                approverId, orgId, connId, execId
        );
        assertEquals(InfrastructureActionExecutionStatus.UNKNOWN, inconclusive.executionStatus());

        // 3. Mismatched provenance from verifier fails closed and preserves UNKNOWN
        InfrastructureActionExecution mismatchedExec = unknownExecution();
        mismatchedExec.setTargetExternalResourceId("i-99999999999999999");
        InfrastructureActionExecutionSnapshot mismatchedSnap = InfrastructureActionExecutionSnapshot.fromPersistedRequest(
                reqWithTarget("i-99999999999999999"),
                registry.findDescriptor("START_EC2_INSTANCE").orElseThrow(),
                sanitizer,
                conn,
                now.minusMinutes(2)
        );
        mismatchedExec.setSnapshotDigest(mismatchedSnap.canonicalDigest());
        TrustedAwsReconciliationEvidence mismatchedEvidence =
                verifiedEvidenceFromVerifier(mismatchedExec, reqWithTarget("i-99999999999999999"), conn, mismatchedSnap, InstanceStateName.RUNNING);
        when(outcomeVerifier.verifyStartEc2Outcome(any(), any(), any(), any())).thenReturn(mismatchedEvidence);
        var mismatched = reconciliationService.reconcileUnknownExecutionWithAwsVerification(
                approverId, orgId, connId, execId
        );
        assertEquals(InfrastructureActionExecutionStatus.UNKNOWN, mismatched.executionStatus());

        // 4. Trusted AWS verification confirming RUNNING transitions UNKNOWN -> SUCCEEDED
        TrustedAwsReconciliationEvidence runningEvidence =
                verifiedEvidenceFromVerifier(unknownExec, req, conn, InstanceStateName.RUNNING);
        when(outcomeVerifier.verifyStartEc2Outcome(any(), any(), any(), any())).thenReturn(runningEvidence);
        var reconciled = reconciliationService.reconcileUnknownExecutionWithAwsVerification(
                approverId, orgId, connId, execId
        );
        assertEquals(InfrastructureActionExecutionStatus.SUCCEEDED, reconciled.executionStatus());
        assertEquals("RECONCILED_SUCCEEDED", reconciled.verificationStatus());
        assertEquals(true, reconciled.resultMetadata().get("reconciled"));
        assertEquals("AWS_EC2_DESCRIBE_INSTANCES", reconciled.resultMetadata().get("verificationSource"));

        // 5. Reconciling again when no longer UNKNOWN -> 409 CONFLICT
        ResponseStatusException conflict = assertThrows(ResponseStatusException.class, () ->
                reconciliationService.reconcileUnknownExecutionWithAwsVerification(
                        approverId, orgId, connId, execId
                ));
        assertEquals(HttpStatus.CONFLICT, conflict.getStatusCode());

        // 6. Cross-tenant lookup -> 404
        UUID otherOrg = UUID.randomUUID();
        when(executionRepo.findActionRequestIdByIdAndOrganizationIdAndCloudConnectionId(execId, otherOrg, connId))
                .thenReturn(Optional.empty());
        assertThrows(ResourceNotFoundException.class, () ->
                reconciliationService.reconcileUnknownExecutionWithAwsVerification(
                        approverId, otherOrg, connId, execId
                ));
    }

    @Test
    void reconciliation_persistsStartedBeforeAwsCallAndBlocksVerifierIfStartedAuditFails() {
        InfrastructureActionExecution unknownExec = unknownExecution();
        InfrastructureActionRequest req = approvedRequest();
        CloudConnection conn = activeAwsConnection();

        when(authService.requireRole(approverId, orgId, OrganizationRole.ADMIN))
                .thenReturn(new OrganizationContext(orgId, approverId, OrganizationRole.ADMIN));
        when(executionRepo.findActionRequestIdByIdAndOrganizationIdAndCloudConnectionId(execId, orgId, connId))
                .thenReturn(Optional.of(reqId));
        when(requestRepo.findByIdAndOrganizationIdAndCloudConnectionIdForUpdate(reqId, orgId, connId))
                .thenReturn(Optional.of(req));
        when(executionRepo.findByIdAndOrganizationIdAndCloudConnectionIdForUpdate(execId, orgId, connId))
                .thenReturn(Optional.of(unknownExec));
        when(connectionRepo.findByIdAndOrganizationId(connId, orgId))
                .thenReturn(Optional.of(conn));
        when(executionRepo.save(any())).thenAnswer(inv -> inv.getArgument(0));

        // 1. If STARTED audit persistence fails, AwsExecutionOutcomeVerifier must never be invoked
        when(auditRepo.insertForOrganizationIdIgnoreDuplicate(
                any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any()
        )).thenThrow(new IllegalStateException("DB audit write failure"));
        assertThrows(IllegalStateException.class, () ->
                reconciliationService.reconcileUnknownExecutionWithAwsVerification(approverId, orgId, connId, execId));
        verifyNoInteractions(outcomeVerifier);

        // 2. When STARTED succeeds, STARTED is persisted before AWS verifier, followed by COMPLETED
        doReturn(1).when(auditRepo).insertForOrganizationIdIgnoreDuplicate(
                any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any());
        TrustedAwsReconciliationEvidence trustedEvidence =
                verifiedEvidenceFromVerifier(unknownExec, req, conn, InstanceStateName.RUNNING);
        when(outcomeVerifier.verifyStartEc2Outcome(any(), any(), any(), any())).thenReturn(trustedEvidence);

        var completed = reconciliationService.reconcileUnknownExecutionWithAwsVerification(
                approverId, orgId, connId, execId);
        assertEquals(InfrastructureActionExecutionStatus.SUCCEEDED, completed.executionStatus());

        InOrder order = inOrder(auditRepo, outcomeVerifier);
        order.verify(auditRepo).insertForOrganizationIdIgnoreDuplicate(
                any(),
                eq(orgId),
                eq(reqId),
                eq(execId),
                org.mockito.ArgumentMatchers.argThat(k -> k != null && k.startsWith("exec:" + execId + ":RECON_START:")),
                eq(approverId),
                eq(InfrastructureActionAuditEventType.EXECUTION_RECONCILIATION_STARTED.name()),
                any(),
                any(),
                any(),
                any()
        );
        order.verify(outcomeVerifier).verifyStartEc2Outcome(any(), any(), any(), any());
        order.verify(auditRepo).insertForOrganizationIdIgnoreDuplicate(
                any(),
                eq(orgId),
                eq(reqId),
                eq(execId),
                any(),
                eq(approverId),
                eq(InfrastructureActionAuditEventType.EXECUTION_RECONCILIATION_COMPLETED.name()),
                any(),
                any(),
                org.mockito.ArgumentMatchers.argThat(json ->
                        json.contains(trustedEvidence.verifiedAt().toString())),
                any()
        );
    }

    @Test
    void recoveryScheduler_remainsInactiveWhenDisabledAndDelegatesWhenEnabled() {
        InfrastructureActionExecutionProperties execProps = new InfrastructureActionExecutionProperties();
        ActionExecutionRecoveryProperties recoveryProps = new ActionExecutionRecoveryProperties();
        ActionExecutionDispatchService dispatchService = mock(ActionExecutionDispatchService.class);
        ActionExecutionWorkerService workerService = mock(ActionExecutionWorkerService.class);

        ActionExecutionRecoveryScheduler scheduler = new ActionExecutionRecoveryScheduler(
                execProps, recoveryProps, dispatchService, workerService);

        // Both disabled by default
        assertFalse(execProps.isExecutionEnabled());
        assertFalse(recoveryProps.isOutboxSchedulerEnabled());
        assertFalse(recoveryProps.isLeaseSchedulerEnabled());
        assertEquals(0, scheduler.runOutboxRecoverySweep());
        assertEquals(0, scheduler.runLeaseRecoverySweep());
        verifyNoInteractions(dispatchService, workerService);

        // Execution disabled still blocks even if scheduler flags are true
        recoveryProps.setOutboxSchedulerEnabled(true);
        recoveryProps.setLeaseSchedulerEnabled(true);
        assertEquals(0, scheduler.runOutboxRecoverySweep());
        assertEquals(0, scheduler.runLeaseRecoverySweep());
        verifyNoInteractions(dispatchService, workerService);

        // Enabled -> delegates with configured batch size
        execProps.setEnabled(true);
        when(dispatchService.dispatchPendingOutboxBatch(20)).thenReturn(2);
        when(workerService.recoverExpiredLeases(any())).thenReturn(1);
        assertEquals(2, scheduler.runOutboxRecoverySweep());
        assertEquals(1, scheduler.runLeaseRecoverySweep());
        verify(dispatchService).dispatchPendingOutboxBatch(20);
        verify(workerService).recoverExpiredLeases(any());
        verify(dispatchService, never()).resetTerminalDispatchForRecovery(any(), any(), any());
        assertNull(null);
    }

    private InfrastructureActionExecution unknownExecution() {
        InfrastructureActionRequest req = approvedRequest();
        CloudConnection conn = activeAwsConnection();
        InfrastructureActionExecutionSnapshot snap = InfrastructureActionExecutionSnapshot.fromPersistedRequest(
                req, registry.getDescriptor(InfrastructureActionType.START_EC2_INSTANCE), sanitizer, conn, now);
        InfrastructureActionExecution e = new InfrastructureActionExecution();
        e.setId(execId);
        e.setOrganizationId(orgId);
        e.setCloudConnectionId(connId);
        e.setActionRequestId(reqId);
        e.setTriggeredByUserId(approverId);
        e.setIdempotencyKey("idem-unknown");
        e.setExecutionStatus(InfrastructureActionExecutionStatus.UNKNOWN);
        e.setAttemptCount(1);
        e.setActionType(InfrastructureActionType.START_EC2_INSTANCE);
        e.setTargetResourceId(resId);
        e.setTargetExternalResourceId("i-0123456789abcdef0");
        e.setTargetResourceType("EC2_INSTANCE");
        e.setAwsAccountId("123456789012");
        e.setAwsRegion("ap-south-1");
        e.setSnapshotVersion(snap.snapshotVersion());
        e.setSnapshotDigest(snap.canonicalDigest());
        e.setApprovedParametersSnapshot(snap.approvedParameters());
        e.setCreatedAt(now);
        return e;
    }

    private InfrastructureActionRequest approvedRequest() {
        InfrastructureActionRequest r = new InfrastructureActionRequest();
        r.setId(reqId);
        r.setOrganizationId(orgId);
        r.setCloudConnectionId(connId);
        r.setTargetResourceId(resId);
        r.setTargetExternalResourceId("i-0123456789abcdef0");
        r.setTargetResourceType("EC2_INSTANCE");
        r.setActionType(InfrastructureActionType.START_EC2_INSTANCE);
        r.setRequestedByUserId(requesterId);
        r.setPlanStatus(InfrastructureActionStatus.VALIDATED_DRY_RUN);
        r.setLifecycleStatus(InfrastructureActionLifecycleStatus.PLANNED);
        r.setApprovalRequired(true);
        r.setApprovalStatus(InfrastructureActionApprovalStatus.APPROVED);
        r.setMinimumApproverRole(OrganizationRole.ADMIN);
        r.setMinimumExecutorRole(OrganizationRole.ADMIN);
        r.setDecidedByUserId(approverId);
        r.setDecidedAt(now.minusMinutes(1));
        r.setExpiresAt(now.plusHours(12));
        r.setSanitizedParameters(Map.of());
        r.setSummary("Start EC2");
        return r;
    }

    private CloudConnection activeAwsConnection() {
        CloudConnection conn = new CloudConnection();
        conn.setId(connId);
        conn.setOrganizationId(orgId);
        conn.setProvider("AWS");
        conn.setStatus("ACTIVE");
        conn.setAccountId("123456789012");
        conn.setRegion("ap-south-1");
        conn.setSyncStatus("SUCCESS");
        conn.setLastSuccessfulSyncAt(now.minusMinutes(5));
        return conn;
    }

    private TrustedAwsReconciliationEvidence verifiedEvidenceFromVerifier(
            InfrastructureActionExecution exec,
            InfrastructureActionRequest req,
            CloudConnection conn,
            InstanceStateName stateName) {
        InfrastructureActionExecutionSnapshot snap = InfrastructureActionExecutionSnapshot.fromPersistedRequest(
                req,
                registry.findDescriptor("START_EC2_INSTANCE").orElseThrow(),
                sanitizer,
                conn,
                exec.getCreatedAt()
        );
        return verifiedEvidenceFromVerifier(exec, req, conn, snap, stateName);
    }

    private TrustedAwsReconciliationEvidence verifiedEvidenceFromVerifier(
            InfrastructureActionExecution exec,
            InfrastructureActionRequest req,
            CloudConnection conn,
            InfrastructureActionExecutionSnapshot snap,
            InstanceStateName stateName) {
        AwsExecutionCredentialProvider credProvider = mock(AwsExecutionCredentialProvider.class);
        when(credProvider.assumeExecutionCredentials(any(), any()))
                .thenReturn(new AwsExecutionCredentialProvider.ExecutionCredentials(
                        AwsSessionCredentials.create("ASIAKEY", "SECRET", "TOKEN"),
                        "arn:aws:iam::123456789012:role/InfraXenExecutionRole",
                        "arn:aws:sts::123456789012:assumed-role/InfraXenExecutionRole/session",
                        conn.getAccountId()));

        Ec2Client ec2 = mock(Ec2Client.class);
        when(ec2.describeInstances(any(DescribeInstancesRequest.class))).thenReturn(
                DescribeInstancesResponse.builder()
                        .reservations(Reservation.builder()
                                .ownerId(conn.getAccountId())
                                .instances(Instance.builder()
                                        .instanceId(exec.getTargetExternalResourceId())
                                        .state(InstanceState.builder().name(stateName).build())
                                        .build())
                                .build())
                        .build()
        );
        Ec2ClientBuilder builder = mock(Ec2ClientBuilder.class);
        when(builder.region(any())).thenReturn(builder);
        when(builder.credentialsProvider(any())).thenReturn(builder);
        when(builder.overrideConfiguration(any(software.amazon.awssdk.core.client.config.ClientOverrideConfiguration.class)))
                .thenReturn(builder);
        when(builder.build()).thenReturn(ec2);

        try (MockedStatic<Ec2Client> ec2Static = mockStatic(Ec2Client.class)) {
            ec2Static.when(Ec2Client::builder).thenReturn(builder);
            AwsExecutionOutcomeVerifier realVerifier = new AwsExecutionOutcomeVerifier(
                    credProvider,
                    new AwsActionExecutionProperties());
            return realVerifier.verifyStartEc2Outcome(exec, req, conn, snap);
        }
    }

    private InfrastructureActionRequest reqWithTarget(String instanceId) {
        InfrastructureActionRequest req = approvedRequest();
        req.setTargetExternalResourceId(instanceId);
        return req;
    }
}
