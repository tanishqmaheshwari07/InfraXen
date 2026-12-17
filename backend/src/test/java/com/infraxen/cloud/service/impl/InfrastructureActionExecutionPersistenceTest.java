package com.infraxen.cloud.service.impl;

import com.infraxen.cloud.actions.InfrastructureActionApprovalPolicy;
import com.infraxen.cloud.actions.InfrastructureActionApprovalStatus;
import com.infraxen.cloud.actions.InfrastructureActionExecutionLifecyclePolicy;
import com.infraxen.cloud.actions.InfrastructureActionExecutionResult;
import com.infraxen.cloud.actions.InfrastructureActionExecutionSnapshot;
import com.infraxen.cloud.actions.InfrastructureActionExecutionStatus;
import com.infraxen.cloud.actions.InfrastructureActionLifecycleStatus;
import com.infraxen.cloud.actions.InfrastructureActionParameterSanitizer;
import com.infraxen.cloud.actions.InfrastructureActionRegistry;
import com.infraxen.cloud.actions.InfrastructureActionStatus;
import com.infraxen.cloud.actions.InfrastructureActionType;
import com.infraxen.cloud.actions.MockInfrastructureActionExecutor;
import com.infraxen.cloud.actions.MockInfrastructureActionExecutor.MockOutcomeMode;
import com.infraxen.cloud.dto.InfrastructureActionExecutionResponse;
import com.infraxen.cloud.entity.CloudConnection;
import com.infraxen.cloud.entity.InfrastructureActionExecution;
import com.infraxen.cloud.entity.InfrastructureActionRequest;
import com.infraxen.cloud.repository.InfrastructureActionExecutionRepository;
import com.infraxen.cloud.repository.InfrastructureActionRequestRepository;
import com.infraxen.common.exception.ResourceNotFoundException;
import com.infraxen.organization.entity.OrganizationRole;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.time.OffsetDateTime;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class InfrastructureActionExecutionPersistenceTest {

    private InfrastructureActionExecutionRepository executionRepository;
    private InfrastructureActionRequestRepository actionRequestRepository;
    private InfrastructureActionExecutionPersistenceServiceImpl service;

    private final InfrastructureActionRegistry registry = new InfrastructureActionRegistry();
    private final InfrastructureActionParameterSanitizer sanitizer = new InfrastructureActionParameterSanitizer();

    private UUID orgId;
    private UUID connId;
    private UUID reqId;
    private UUID resId;
    private UUID actorId;
    private CloudConnection connection;
    private InfrastructureActionRequest approvedRequest;
    private InfrastructureActionExecutionSnapshot snapshot;

    @BeforeEach
    void setUp() {
        executionRepository = mock(InfrastructureActionExecutionRepository.class);
        actionRequestRepository = mock(InfrastructureActionRequestRepository.class);
        service = new InfrastructureActionExecutionPersistenceServiceImpl(
                executionRepository,
                actionRequestRepository,
                new InfrastructureActionExecutionLifecyclePolicy(),
                sanitizer
        );

        orgId = UUID.randomUUID();
        connId = UUID.randomUUID();
        reqId = UUID.randomUUID();
        resId = UUID.randomUUID();
        actorId = UUID.randomUUID();
        OffsetDateTime now = OffsetDateTime.now();

        connection = new CloudConnection();
        connection.setId(connId);
        connection.setOrganizationId(orgId);
        connection.setProvider("AWS");
        connection.setStatus("CONNECTED");
        connection.setAccountId("123456789012");
        connection.setRegion("ap-south-1");
        connection.setLastSuccessfulSyncAt(now.minusMinutes(10));

        approvedRequest = new InfrastructureActionRequest();
        approvedRequest.setId(reqId);
        approvedRequest.setOrganizationId(orgId);
        approvedRequest.setCloudConnectionId(connId);
        approvedRequest.setTargetResourceId(resId);
        approvedRequest.setTargetExternalResourceId("i-0abc123");
        approvedRequest.setTargetResourceType("EC2_INSTANCE");
        approvedRequest.setActionType(InfrastructureActionType.START_EC2_INSTANCE);
        approvedRequest.setRequestedByUserId(UUID.randomUUID());
        approvedRequest.setPlanStatus(InfrastructureActionStatus.VALIDATED_DRY_RUN);
        approvedRequest.setLifecycleStatus(InfrastructureActionLifecycleStatus.PLANNED);
        approvedRequest.setApprovalRequired(true);
        approvedRequest.setApprovalStatus(InfrastructureActionApprovalStatus.APPROVED);
        approvedRequest.setMinimumApproverRole(OrganizationRole.ADMIN);
        approvedRequest.setMinimumExecutorRole(OrganizationRole.ADMIN);
        approvedRequest.setDecidedByUserId(actorId);
        approvedRequest.setDecidedAt(now.minusMinutes(2));
        approvedRequest.setSanitizedParameters(Map.of());
        approvedRequest.setSummary("Start EC2");

        snapshot = InfrastructureActionExecutionSnapshot.fromPersistedRequest(
                approvedRequest,
                registry.getDescriptor(InfrastructureActionType.START_EC2_INSTANCE),
                sanitizer,
                connection,
                now
        );
    }

    @Test
    void createQueuedExecution_persistsSnapshotAndHandlesIdempotencyAndConflicts() {
        when(actionRequestRepository.findByIdAndOrganizationIdAndCloudConnectionIdForUpdate(reqId, orgId, connId))
                .thenReturn(Optional.of(approvedRequest));
        when(executionRepository.findByOrganizationIdAndIdempotencyKey(orgId, "idem-1"))
                .thenReturn(Optional.empty());
        when(executionRepository.findFirstByActionRequestIdAndOrganizationIdAndExecutionStatusIn(eq(reqId), eq(orgId), any()))
                .thenReturn(Optional.empty());
        when(executionRepository.insertQueuedExecutionIfAbsent(
                any(), eq(orgId), eq(connId), eq(reqId), eq(actorId), eq("idem-1"),
                any(), eq(0), any(), any(), any(), any(), any(), any(), any(Integer.class),
                any(), any(), any(), eq(0), any(), any(), any(), any()
        )).thenReturn(1);

        InfrastructureActionExecutionResponse created = service.createQueuedExecution(
                actorId, snapshot, connection, "idem-1");

        assertNotNull(created.executionId());
        assertEquals(InfrastructureActionExecutionStatus.QUEUED, created.executionStatus());
        assertEquals(0, created.attemptCount());
        assertEquals("idem-1", created.idempotencyKey());
        assertEquals("i-0abc123", created.targetExternalResourceId());

        // Same idempotency key + same actionRequestId returns existing record without inserting a second
        InfrastructureActionExecution existing = new InfrastructureActionExecution();
        existing.setId(created.executionId());
        existing.setOrganizationId(orgId);
        existing.setCloudConnectionId(connId);
        existing.setActionRequestId(reqId);
        existing.setTriggeredByUserId(actorId);
        existing.setIdempotencyKey("idem-1");
        existing.setExecutionStatus(InfrastructureActionExecutionStatus.QUEUED);
        existing.setActionType(InfrastructureActionType.START_EC2_INSTANCE);
        existing.setTargetExternalResourceId("i-0abc123");
        existing.setTargetResourceType("EC2_INSTANCE");
        existing.setSnapshotDigest(snapshot.canonicalDigest());
        when(executionRepository.findByOrganizationIdAndIdempotencyKey(orgId, "idem-1"))
                .thenReturn(Optional.of(existing));

        InfrastructureActionExecutionResponse reused = service.createQueuedExecution(
                actorId, snapshot, connection, "idem-1");
        assertEquals(created.executionId(), reused.executionId());
        verify(executionRepository).insertQueuedExecutionIfAbsent(
                any(), eq(orgId), eq(connId), eq(reqId), eq(actorId), eq("idem-1"),
                any(), eq(0), any(), any(), any(), any(), any(), any(), any(Integer.class),
                any(), any(), any(), eq(0), any(), any(), any(), any()
        );

        // Active execution for same request with different key -> 409 CONFLICT
        when(executionRepository.findByOrganizationIdAndIdempotencyKey(orgId, "idem-2"))
                .thenReturn(Optional.empty());
        when(executionRepository.findFirstByActionRequestIdAndOrganizationIdAndExecutionStatusIn(eq(reqId), eq(orgId), any()))
                .thenReturn(Optional.of(existing));
        ResponseStatusException conflict = assertThrows(ResponseStatusException.class,
                () -> service.createQueuedExecution(actorId, snapshot, connection, "idem-2"));
        assertEquals(HttpStatus.CONFLICT, conflict.getStatusCode());

        // Concurrent DB unique conflict handled via ON CONFLICT DO NOTHING (0 rows inserted) -> 409 CONFLICT
        when(executionRepository.findFirstByActionRequestIdAndOrganizationIdAndExecutionStatusIn(eq(reqId), eq(orgId), any()))
                .thenReturn(Optional.empty());
        when(executionRepository.insertQueuedExecutionIfAbsent(
                any(), eq(orgId), eq(connId), eq(reqId), eq(actorId), eq("idem-2"),
                any(), eq(0), any(), any(), any(), any(), any(), any(), any(Integer.class),
                any(), any(), any(), eq(0), any(), any(), any(), any()
        )).thenReturn(0);
        ResponseStatusException raceConflict = assertThrows(ResponseStatusException.class,
                () -> service.createQueuedExecution(actorId, snapshot, connection, "idem-2"));
        assertEquals(HttpStatus.CONFLICT, raceConflict.getStatusCode());
    }

    @Test
    void lifecycleTransitions_claimAndRecordOutcomesWithSanitizationAndUnknownLockout() {
        UUID execId = UUID.randomUUID();
        InfrastructureActionExecution entity = new InfrastructureActionExecution();
        entity.setId(execId);
        entity.setOrganizationId(orgId);
        entity.setCloudConnectionId(connId);
        entity.setActionRequestId(reqId);
        entity.setTriggeredByUserId(actorId);
        entity.setIdempotencyKey("idem-claim");
        entity.setExecutionStatus(InfrastructureActionExecutionStatus.QUEUED);
        entity.setActionType(InfrastructureActionType.START_EC2_INSTANCE);
        entity.setTargetExternalResourceId("i-0abc123");
        entity.setTargetResourceType("EC2_INSTANCE");

        when(executionRepository.findByIdAndOrganizationIdAndCloudConnectionIdForUpdate(execId, orgId, connId))
                .thenReturn(Optional.of(entity));
        when(executionRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        // QUEUED -> RUNNING
        InfrastructureActionExecutionResponse claimed = service.claimQueuedExecution(
                orgId, connId, execId, "worker-1", OffsetDateTime.now().plusMinutes(5));
        assertEquals(InfrastructureActionExecutionStatus.RUNNING, claimed.executionStatus());
        assertEquals(1, claimed.attemptCount());
        assertNotNull(claimed.startedAt());

        // RUNNING -> UNKNOWN with sensitive failure message scrubbed
        InfrastructureActionExecutionResult unknownResult = new InfrastructureActionExecutionResult(
                InfrastructureActionExecutionStatus.UNKNOWN,
                "OUTCOME_UNKNOWN",
                "NETWORK_TIMEOUT",
                "Socket timeout; sessionToken=abc123secret " + "x".repeat(600),
                Map.of("mockExecutor", true, "secret", "should-redact")
        );
        InfrastructureActionExecutionResponse recorded = service.recordExecutionOutcome(
                orgId, connId, execId, unknownResult);
        assertEquals(InfrastructureActionExecutionStatus.UNKNOWN, recorded.executionStatus());
        assertNull(recorded.completedAt());
        assertTrue(recorded.failureMessage().contains("[REDACTED]"));
        assertFalse(recorded.failureMessage().contains("abc123secret"));
        assertEquals(500, recorded.failureMessage().length());
        assertEquals("[REDACTED]", recorded.resultMetadata().get("secret"));

        // UNKNOWN cannot be claimed back to RUNNING
        ResponseStatusException retryBlocked = assertThrows(ResponseStatusException.class,
                () -> service.claimQueuedExecution(orgId, connId, execId, "worker-2", OffsetDateTime.now().plusMinutes(5)));
        assertEquals(HttpStatus.CONFLICT, retryBlocked.getStatusCode());

        // UNKNOWN cannot be overwritten via recordExecutionOutcome (must use trusted reconciliation)
        ResponseStatusException outcomeBlockedOnUnknown = assertThrows(ResponseStatusException.class,
                () -> service.recordExecutionOutcome(orgId, connId, execId, new InfrastructureActionExecutionResult(
                        InfrastructureActionExecutionStatus.SUCCEEDED, "SPOOFED", null, null, Map.of())));
        assertEquals(HttpStatus.CONFLICT, outcomeBlockedOnUnknown.getStatusCode());

        // QUEUED -> CANCELLED works cleanly under Request -> Execution lock, and rejects non-QUEUED
        UUID cancelExecId = UUID.randomUUID();
        InfrastructureActionExecution queuedForCancel = new InfrastructureActionExecution();
        queuedForCancel.setId(cancelExecId);
        queuedForCancel.setOrganizationId(orgId);
        queuedForCancel.setCloudConnectionId(connId);
        queuedForCancel.setActionRequestId(reqId);
        queuedForCancel.setTriggeredByUserId(actorId);
        queuedForCancel.setIdempotencyKey("idem-cancel");
        queuedForCancel.setExecutionStatus(InfrastructureActionExecutionStatus.QUEUED);
        queuedForCancel.setActionType(InfrastructureActionType.START_EC2_INSTANCE);
        queuedForCancel.setTargetExternalResourceId("i-0abc123");
        queuedForCancel.setTargetResourceType("EC2_INSTANCE");

        when(executionRepository.findActionRequestIdByIdAndOrganizationIdAndCloudConnectionId(cancelExecId, orgId, connId))
                .thenReturn(Optional.of(reqId));
        when(actionRequestRepository.findByIdAndOrganizationIdAndCloudConnectionIdForUpdate(reqId, orgId, connId))
                .thenReturn(Optional.of(approvedRequest));
        when(executionRepository.findByIdAndOrganizationIdAndCloudConnectionIdForUpdate(cancelExecId, orgId, connId))
                .thenReturn(Optional.of(queuedForCancel));

        InfrastructureActionExecutionResponse cancelled = service.cancelQueuedExecution(
                actorId, orgId, connId, cancelExecId, "User cancelled");
        assertEquals(InfrastructureActionExecutionStatus.CANCELLED, cancelled.executionStatus());
        assertNotNull(cancelled.completedAt());

        ResponseStatusException doubleCancel = assertThrows(ResponseStatusException.class,
                () -> service.cancelQueuedExecution(actorId, orgId, connId, cancelExecId, "Again"));
        assertEquals(HttpStatus.CONFLICT, doubleCancel.getStatusCode());

        // Cross-tenant lookup returns 404
        UUID otherOrg = UUID.randomUUID();
        when(executionRepository.findByIdAndOrganizationIdAndCloudConnectionId(execId, otherOrg, connId))
                .thenReturn(Optional.empty());
        assertThrows(ResourceNotFoundException.class,
                () -> service.getExecution(otherOrg, connId, execId));
        verify(executionRepository, never()).delete(any());
    }

    @Test
    void mockExecutor_returnsControlledSimulatedOutcomesWithoutAwsCalls() {
        InfrastructureActionApprovalPolicy.ServerSideExecutionContext ctx =
                new InfrastructureActionApprovalPolicy.ServerSideExecutionContext(
                        true, true, actorId, OrganizationRole.ADMIN, true,
                        registry.getDescriptor(InfrastructureActionType.START_EC2_INSTANCE),
                        InfrastructureActionStatus.VALIDATED_DRY_RUN, UUID.randomUUID(),
                        null, false, OffsetDateTime.now()
                );
        var cmd = new com.infraxen.cloud.actions.InfrastructureActionExecutionCommand(
                UUID.randomUUID(), orgId, connId, reqId, UUID.randomUUID(),
                InfrastructureActionType.START_EC2_INSTANCE, resId, "i-0abc123",
                "EC2_INSTANCE", "123456789012", "ap-south-1", Map.of(), ctx
        );

        var successMock = new MockInfrastructureActionExecutor(
                InfrastructureActionType.START_EC2_INSTANCE, MockOutcomeMode.SIMULATED_SUCCESS);
        InfrastructureActionExecutionResult res = successMock.execute(cmd);
        assertEquals(InfrastructureActionExecutionStatus.SUCCEEDED, res.outcomeStatus());
        assertEquals("MOCK_SIMULATED_ONLY", res.verificationStatus());
        assertEquals(true, res.sanitizedResultMetadata().get("mockExecutor"));
        assertEquals(true, res.sanitizedResultMetadata().get("simulated"));
        assertEquals(false, res.sanitizedResultMetadata().get("realAwsExecuted"));

        assertEquals(InfrastructureActionExecutionStatus.FAILED,
                new MockInfrastructureActionExecutor(InfrastructureActionType.START_EC2_INSTANCE, MockOutcomeMode.SIMULATED_FAILURE)
                        .execute(cmd).outcomeStatus());
        assertEquals(InfrastructureActionExecutionStatus.TIMED_OUT,
                new MockInfrastructureActionExecutor(InfrastructureActionType.START_EC2_INSTANCE, MockOutcomeMode.SIMULATED_TIMEOUT)
                        .execute(cmd).outcomeStatus());
        assertEquals(InfrastructureActionExecutionStatus.UNKNOWN,
                new MockInfrastructureActionExecutor(InfrastructureActionType.START_EC2_INSTANCE, MockOutcomeMode.SIMULATED_UNKNOWN)
                        .execute(cmd).outcomeStatus());
    }
}
