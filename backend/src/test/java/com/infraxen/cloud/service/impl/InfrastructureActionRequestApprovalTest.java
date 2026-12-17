package com.infraxen.cloud.service.impl;

import com.infraxen.cloud.actions.InfrastructureActionApprovalPolicy;
import com.infraxen.cloud.actions.InfrastructureActionApprovalStatus;
import com.infraxen.cloud.actions.InfrastructureActionAuditEventType;
import com.infraxen.cloud.actions.InfrastructureActionDryRunEngine;
import com.infraxen.cloud.actions.InfrastructureActionLifecycleStatus;
import com.infraxen.cloud.actions.InfrastructureActionParameterSanitizer;
import com.infraxen.cloud.actions.InfrastructureActionRegistry;
import com.infraxen.cloud.actions.InfrastructureActionStatus;
import com.infraxen.cloud.actions.InfrastructureActionType;
import com.infraxen.cloud.dto.InfrastructureActionApprovalDecisionRequest;
import com.infraxen.cloud.dto.InfrastructureActionRequestResponse;
import com.infraxen.cloud.entity.InfrastructureActionAuditEvent;
import com.infraxen.cloud.entity.InfrastructureActionRequest;
import com.infraxen.cloud.repository.CloudConnectionRepository;
import com.infraxen.cloud.repository.CloudResourceRelationshipRepository;
import com.infraxen.cloud.repository.CloudResourceRepository;
import com.infraxen.cloud.repository.InfrastructureActionAuditEventRepository;
import com.infraxen.cloud.repository.InfrastructureActionRequestRepository;
import com.infraxen.common.exception.ResourceNotFoundException;
import com.infraxen.organization.entity.OrganizationRole;
import com.infraxen.organization.security.OrganizationContext;
import com.infraxen.organization.service.OrganizationAuthorizationService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.ReentrantLock;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class InfrastructureActionRequestApprovalTest {

    private OrganizationAuthorizationService authorizationService;
    private InfrastructureActionRequestRepository actionRequestRepository;
    private InfrastructureActionAuditEventRepository auditEventRepository;
    private InfrastructureActionRequestServiceImpl service;

    private final UUID orgId = UUID.randomUUID();
    private final UUID connId = UUID.randomUUID();
    private final UUID requesterId = UUID.randomUUID();
    private final UUID adminId = UUID.randomUUID();
    private final UUID ownerId = UUID.randomUUID();
    private final UUID memberId = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        authorizationService = mock(OrganizationAuthorizationService.class);
        actionRequestRepository = mock(InfrastructureActionRequestRepository.class);
        auditEventRepository = mock(InfrastructureActionAuditEventRepository.class);

        InfrastructureActionApprovalPolicy policy = new InfrastructureActionApprovalPolicy();
        service = new InfrastructureActionRequestServiceImpl(
                authorizationService,
                mock(CloudConnectionRepository.class),
                mock(CloudResourceRepository.class),
                mock(CloudResourceRelationshipRepository.class),
                new InfrastructureActionRegistry(),
                new InfrastructureActionDryRunEngine(policy),
                policy,
                new InfrastructureActionParameterSanitizer(),
                actionRequestRepository,
                auditEventRepository
        );

        when(authorizationService.requireMembership(adminId, orgId))
                .thenReturn(new OrganizationContext(orgId, adminId, OrganizationRole.ADMIN));
        when(authorizationService.requireMembership(ownerId, orgId))
                .thenReturn(new OrganizationContext(orgId, ownerId, OrganizationRole.OWNER));
        when(authorizationService.requireMembership(memberId, orgId))
                .thenReturn(new OrganizationContext(orgId, memberId, OrganizationRole.MEMBER));
        when(authorizationService.requireMembership(requesterId, orgId))
                .thenReturn(new OrganizationContext(orgId, requesterId, OrganizationRole.OWNER));
    }

    @Test
    void validApprovalAndRejection_persistDecisionAndSingleAuditEvent() {
        InfrastructureActionRequest stopReq = plannedRequest(
                InfrastructureActionType.STOP_EC2_INSTANCE, OrganizationRole.ADMIN, true, InfrastructureActionApprovalStatus.REQUIRED
        );
        List<InfrastructureActionAuditEvent> savedEvents = new ArrayList<>();
        when(actionRequestRepository.findByIdAndOrganizationIdAndCloudConnectionIdForUpdate(stopReq.getId(), orgId, connId))
                .thenReturn(Optional.of(stopReq));
        when(actionRequestRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(auditEventRepository.save(any())).thenAnswer(inv -> {
            InfrastructureActionAuditEvent e = inv.getArgument(0);
            savedEvents.add(e);
            return e;
        });

        InfrastructureActionRequestResponse approved = service.decideActionRequestApproval(
                adminId, orgId, connId, stopReq.getId(),
                new InfrastructureActionApprovalDecisionRequest("APPROVE", "Reviewed maintenance window")
        );
        assertEquals(InfrastructureActionApprovalStatus.APPROVED, approved.approvalStatus());
        assertEquals(adminId, approved.decidedByUserId());
        assertNotNull(approved.decidedAt());
        assertEquals("Reviewed maintenance window", approved.decisionReason());
        assertFalse(approved.executionSupported());
        assertEquals(1, savedEvents.size());
        assertEquals(InfrastructureActionAuditEventType.ACTION_REQUEST_APPROVED, savedEvents.get(0).getEventType());
        assertEquals("REQUIRED", savedEvents.get(0).getPreviousState());
        assertEquals("APPROVED", savedEvents.get(0).getNewState());

        // Cannot decide again once APPROVED -> 409 and no second event
        ResponseStatusException secondAttempt = assertThrows(ResponseStatusException.class,
                () -> service.decideActionRequestApproval(
                        ownerId, orgId, connId, stopReq.getId(),
                        new InfrastructureActionApprovalDecisionRequest("REJECT", "Too late")
                ));
        assertEquals(HttpStatus.CONFLICT, secondAttempt.getStatusCode());
        assertEquals(1, savedEvents.size());

        // Separate request rejected by OWNER -> REJECTED + ACTION_REQUEST_REJECTED
        InfrastructureActionRequest deleteReq = plannedRequest(
                InfrastructureActionType.DELETE_EBS_VOLUME, OrganizationRole.OWNER, true, InfrastructureActionApprovalStatus.REQUIRED
        );
        when(actionRequestRepository.findByIdAndOrganizationIdAndCloudConnectionIdForUpdate(deleteReq.getId(), orgId, connId))
                .thenReturn(Optional.of(deleteReq));

        InfrastructureActionRequestResponse rejected = service.decideActionRequestApproval(
                ownerId, orgId, connId, deleteReq.getId(),
                new InfrastructureActionApprovalDecisionRequest("REJECT", "Volume still needed")
        );
        assertEquals(InfrastructureActionApprovalStatus.REJECTED, rejected.approvalStatus());
        assertEquals(2, savedEvents.size());
        assertEquals(InfrastructureActionAuditEventType.ACTION_REQUEST_REJECTED, savedEvents.get(1).getEventType());

        // Already REJECTED cannot be decided again
        assertThrows(ResponseStatusException.class, () -> service.decideActionRequestApproval(
                ownerId, orgId, connId, deleteReq.getId(),
                new InfrastructureActionApprovalDecisionRequest("APPROVE", "Retry")
        ));
    }

    @Test
    void enforcesSelfApprovalInsufficientRoleSafeActionMissingPolicyStatesAndTenancy() {
        InfrastructureActionRequest stopReq = plannedRequest(
                InfrastructureActionType.STOP_EC2_INSTANCE, OrganizationRole.ADMIN, true, InfrastructureActionApprovalStatus.REQUIRED
        );
        when(actionRequestRepository.findByIdAndOrganizationIdAndCloudConnectionIdForUpdate(stopReq.getId(), orgId, connId))
                .thenReturn(Optional.of(stopReq));

        // Self-approval and self-rejection prohibited even for OWNER
        assertEquals(HttpStatus.FORBIDDEN, assertThrows(ResponseStatusException.class,
                () -> service.decideActionRequestApproval(
                        requesterId, orgId, connId, stopReq.getId(),
                        new InfrastructureActionApprovalDecisionRequest("APPROVE", "Self")
                )).getStatusCode());
        assertEquals(HttpStatus.FORBIDDEN, assertThrows(ResponseStatusException.class,
                () -> service.decideActionRequestApproval(
                        requesterId, orgId, connId, stopReq.getId(),
                        new InfrastructureActionApprovalDecisionRequest("REJECT", "Self")
                )).getStatusCode());

        // MEMBER cannot approve ADMIN action
        assertEquals(HttpStatus.FORBIDDEN, assertThrows(ResponseStatusException.class,
                () -> service.decideActionRequestApproval(
                        memberId, orgId, connId, stopReq.getId(),
                        new InfrastructureActionApprovalDecisionRequest("APPROVE", "Member")
                )).getStatusCode());

        // ADMIN cannot approve destructive OWNER action
        InfrastructureActionRequest deleteReq = plannedRequest(
                InfrastructureActionType.DELETE_EBS_VOLUME, OrganizationRole.OWNER, true, InfrastructureActionApprovalStatus.REQUIRED
        );
        when(actionRequestRepository.findByIdAndOrganizationIdAndCloudConnectionIdForUpdate(deleteReq.getId(), orgId, connId))
                .thenReturn(Optional.of(deleteReq));
        assertEquals(HttpStatus.FORBIDDEN, assertThrows(ResponseStatusException.class,
                () -> service.decideActionRequestApproval(
                        adminId, orgId, connId, deleteReq.getId(),
                        new InfrastructureActionApprovalDecisionRequest("APPROVE", "Admin")
                )).getStatusCode());

        // Safe action (NOT_REQUIRED) cannot enter approval workflow
        InfrastructureActionRequest safeReq = plannedRequest(
                InfrastructureActionType.STOP_EC2_INSTANCE, null, false, InfrastructureActionApprovalStatus.NOT_REQUIRED
        );
        when(actionRequestRepository.findByIdAndOrganizationIdAndCloudConnectionIdForUpdate(safeReq.getId(), orgId, connId))
                .thenReturn(Optional.of(safeReq));
        assertEquals(HttpStatus.CONFLICT, assertThrows(ResponseStatusException.class,
                () -> service.decideActionRequestApproval(
                        ownerId, orgId, connId, safeReq.getId(),
                        new InfrastructureActionApprovalDecisionRequest("APPROVE", "Safe")
                )).getStatusCode());

        // Missing minimumApproverRole fails closed
        InfrastructureActionRequest brokenPolicy = plannedRequest(
                InfrastructureActionType.STOP_EC2_INSTANCE, null, true, InfrastructureActionApprovalStatus.REQUIRED
        );
        when(actionRequestRepository.findByIdAndOrganizationIdAndCloudConnectionIdForUpdate(brokenPolicy.getId(), orgId, connId))
                .thenReturn(Optional.of(brokenPolicy));
        assertEquals(HttpStatus.CONFLICT, assertThrows(ResponseStatusException.class,
                () -> service.decideActionRequestApproval(
                        ownerId, orgId, connId, brokenPolicy.getId(),
                        new InfrastructureActionApprovalDecisionRequest("APPROVE", "Missing role")
                )).getStatusCode());

        // CANCELLED and EXPIRED lifecycle/expiresAt cannot be approved
        InfrastructureActionRequest cancelled = plannedRequest(
                InfrastructureActionType.STOP_EC2_INSTANCE, OrganizationRole.ADMIN, true, InfrastructureActionApprovalStatus.CANCELLED
        );
        cancelled.setLifecycleStatus(InfrastructureActionLifecycleStatus.CANCELLED);
        when(actionRequestRepository.findByIdAndOrganizationIdAndCloudConnectionIdForUpdate(cancelled.getId(), orgId, connId))
                .thenReturn(Optional.of(cancelled));
        assertEquals(HttpStatus.CONFLICT, assertThrows(ResponseStatusException.class,
                () -> service.decideActionRequestApproval(
                        ownerId, orgId, connId, cancelled.getId(),
                        new InfrastructureActionApprovalDecisionRequest("APPROVE", "Cancelled")
                )).getStatusCode());

        InfrastructureActionRequest expired = plannedRequest(
                InfrastructureActionType.STOP_EC2_INSTANCE, OrganizationRole.ADMIN, true, InfrastructureActionApprovalStatus.REQUIRED
        );
        expired.setExpiresAt(OffsetDateTime.now().minusMinutes(1));
        when(actionRequestRepository.findByIdAndOrganizationIdAndCloudConnectionIdForUpdate(expired.getId(), orgId, connId))
                .thenReturn(Optional.of(expired));
        assertEquals(HttpStatus.CONFLICT, assertThrows(ResponseStatusException.class,
                () -> service.decideActionRequestApproval(
                        ownerId, orgId, connId, expired.getId(),
                        new InfrastructureActionApprovalDecisionRequest("APPROVE", "Expired")
                )).getStatusCode());

        // Cross-tenant / missing request -> 404
        UUID foreignReqId = UUID.randomUUID();
        when(actionRequestRepository.findByIdAndOrganizationIdAndCloudConnectionIdForUpdate(foreignReqId, orgId, connId))
                .thenReturn(Optional.empty());
        assertThrows(ResourceNotFoundException.class, () -> service.decideActionRequestApproval(
                ownerId, orgId, connId, foreignReqId,
                new InfrastructureActionApprovalDecisionRequest("APPROVE", "Cross-tenant")
        ));

        // Zero audit events appended on any failed decision
        verifyNoInteractions(auditEventRepository);
    }

    @Test
    void policyDriftProtection_appliesStricterCurrentRoleAndNeverDowngrades() {
        // Stale snapshot has ADMIN for DELETE_EBS_VOLUME, but current policy requires OWNER
        InfrastructureActionRequest driftedDelete = plannedRequest(
                InfrastructureActionType.DELETE_EBS_VOLUME, OrganizationRole.ADMIN, true, InfrastructureActionApprovalStatus.REQUIRED
        );
        when(actionRequestRepository.findByIdAndOrganizationIdAndCloudConnectionIdForUpdate(driftedDelete.getId(), orgId, connId))
                .thenReturn(Optional.of(driftedDelete));

        assertEquals(HttpStatus.FORBIDDEN, assertThrows(ResponseStatusException.class,
                () -> service.decideActionRequestApproval(
                        adminId, orgId, connId, driftedDelete.getId(),
                        new InfrastructureActionApprovalDecisionRequest("APPROVE", "Attempt with stale ADMIN snapshot")
                )).getStatusCode());

        // Persisted OWNER for STOP_EC2_INSTANCE (stricter than current ADMIN) is never downgraded
        InfrastructureActionRequest stricterStop = plannedRequest(
                InfrastructureActionType.STOP_EC2_INSTANCE, OrganizationRole.OWNER, true, InfrastructureActionApprovalStatus.REQUIRED
        );
        when(actionRequestRepository.findByIdAndOrganizationIdAndCloudConnectionIdForUpdate(stricterStop.getId(), orgId, connId))
                .thenReturn(Optional.of(stricterStop));

        assertEquals(HttpStatus.FORBIDDEN, assertThrows(ResponseStatusException.class,
                () -> service.decideActionRequestApproval(
                        adminId, orgId, connId, stricterStop.getId(),
                        new InfrastructureActionApprovalDecisionRequest("APPROVE", "Should not downgrade OWNER snapshot")
                )).getStatusCode());

        verifyNoInteractions(auditEventRepository);
    }

    @Test
    void concurrentApproveAndApprove_serializedLockProducesSingleDecisionAndAuditEvent() throws Exception {
        InfrastructureActionRequest shared = plannedRequest(
                InfrastructureActionType.STOP_EC2_INSTANCE, OrganizationRole.ADMIN, true, InfrastructureActionApprovalStatus.REQUIRED
        );
        ReentrantLock simulatedLock = new ReentrantLock();
        AtomicInteger auditSaves = new AtomicInteger();

        when(actionRequestRepository.findByIdAndOrganizationIdAndCloudConnectionIdForUpdate(shared.getId(), orgId, connId))
                .thenAnswer(inv -> {
                    simulatedLock.lock();
                    return Optional.of(shared);
                });
        when(actionRequestRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(auditEventRepository.save(any())).thenAnswer(inv -> {
            auditSaves.incrementAndGet();
            return inv.getArgument(0);
        });

        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch go = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<HttpStatus> f1 = pool.submit(() -> runDecision(adminId, shared.getId(), "APPROVE", ready, go, simulatedLock));
            Future<HttpStatus> f2 = pool.submit(() -> runDecision(ownerId, shared.getId(), "APPROVE", ready, go, simulatedLock));
            ready.await();
            go.countDown();

            List<HttpStatus> results = List.of(f1.get(), f2.get());
            assertTrue(results.contains(HttpStatus.OK));
            assertTrue(results.contains(HttpStatus.CONFLICT));
            assertEquals(1, auditSaves.get());
            assertEquals(InfrastructureActionApprovalStatus.APPROVED, shared.getApprovalStatus());
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void concurrentCancelAndApprove_serializedLockPreventsContradictoryState() throws Exception {
        InfrastructureActionRequest shared = plannedRequest(
                InfrastructureActionType.STOP_EC2_INSTANCE, OrganizationRole.ADMIN, true, InfrastructureActionApprovalStatus.REQUIRED
        );
        ReentrantLock simulatedLock = new ReentrantLock();
        AtomicInteger auditSaves = new AtomicInteger();

        when(actionRequestRepository.findByIdAndOrganizationIdAndCloudConnectionIdForUpdate(shared.getId(), orgId, connId))
                .thenAnswer(inv -> {
                    simulatedLock.lock();
                    return Optional.of(shared);
                });
        when(actionRequestRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(auditEventRepository.save(any())).thenAnswer(inv -> {
            auditSaves.incrementAndGet();
            return inv.getArgument(0);
        });

        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch go = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<HttpStatus> cancelFuture = pool.submit(() -> {
                ready.countDown();
                go.await();
                try {
                    service.cancelActionRequest(ownerId, orgId, connId, shared.getId());
                    return HttpStatus.OK;
                } catch (ResponseStatusException ex) {
                    return HttpStatus.valueOf(ex.getStatusCode().value());
                } finally {
                    if (simulatedLock.isHeldByCurrentThread()) {
                        simulatedLock.unlock();
                    }
                }
            });
            Future<HttpStatus> approveFuture = pool.submit(
                    () -> runDecision(adminId, shared.getId(), "APPROVE", ready, go, simulatedLock)
            );
            ready.await();
            go.countDown();

            HttpStatus cancelStatus = cancelFuture.get();
            HttpStatus approveStatus = approveFuture.get();

            // Either cancel wins first (approve -> 409, CANCELLED/CANCELLED),
            // or approve wins first (cancel -> 409, PLANNED/APPROVED). Exactly one succeeds.
            assertEquals(1, auditSaves.get());
            if (cancelStatus == HttpStatus.OK) {
                assertEquals(HttpStatus.CONFLICT, approveStatus);
                assertEquals(InfrastructureActionLifecycleStatus.CANCELLED, shared.getLifecycleStatus());
                assertEquals(InfrastructureActionApprovalStatus.CANCELLED, shared.getApprovalStatus());
            } else {
                assertEquals(HttpStatus.CONFLICT, cancelStatus);
                assertEquals(HttpStatus.OK, approveStatus);
                assertEquals(InfrastructureActionLifecycleStatus.PLANNED, shared.getLifecycleStatus());
                assertEquals(InfrastructureActionApprovalStatus.APPROVED, shared.getApprovalStatus());
            }
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void concurrentApproveAndReject_serializedLockProducesSingleDecisionAndAuditEvent() throws Exception {
        InfrastructureActionRequest shared = plannedRequest(
                InfrastructureActionType.STOP_EC2_INSTANCE, OrganizationRole.ADMIN, true, InfrastructureActionApprovalStatus.REQUIRED
        );
        ReentrantLock simulatedLock = new ReentrantLock();
        AtomicInteger auditSaves = new AtomicInteger();

        when(actionRequestRepository.findByIdAndOrganizationIdAndCloudConnectionIdForUpdate(shared.getId(), orgId, connId))
                .thenAnswer(inv -> {
                    simulatedLock.lock();
                    return Optional.of(shared);
                });
        when(actionRequestRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(auditEventRepository.save(any())).thenAnswer(inv -> {
            auditSaves.incrementAndGet();
            return inv.getArgument(0);
        });

        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch go = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<HttpStatus> f1 = pool.submit(() -> runDecision(adminId, shared.getId(), "APPROVE", ready, go, simulatedLock));
            Future<HttpStatus> f2 = pool.submit(() -> runDecision(ownerId, shared.getId(), "REJECT", ready, go, simulatedLock));
            ready.await();
            go.countDown();

            List<HttpStatus> results = List.of(f1.get(), f2.get());
            assertTrue(results.contains(HttpStatus.OK));
            assertTrue(results.contains(HttpStatus.CONFLICT));
            assertEquals(1, auditSaves.get());
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void auditSaveFailure_propagatesExceptionForTransactionRollback() {
        InfrastructureActionRequest stopReq = plannedRequest(
                InfrastructureActionType.STOP_EC2_INSTANCE, OrganizationRole.ADMIN, true, InfrastructureActionApprovalStatus.REQUIRED
        );
        when(actionRequestRepository.findByIdAndOrganizationIdAndCloudConnectionIdForUpdate(stopReq.getId(), orgId, connId))
                .thenReturn(Optional.of(stopReq));
        when(actionRequestRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(auditEventRepository.save(any())).thenThrow(new IllegalStateException("Simulated audit DB failure"));

        assertThrows(IllegalStateException.class, () -> service.decideActionRequestApproval(
                adminId, orgId, connId, stopReq.getId(),
                new InfrastructureActionApprovalDecisionRequest("APPROVE", "Rollback test")
        ));
        verify(actionRequestRepository).save(any());
    }

    private HttpStatus runDecision(
            UUID actorId, UUID reqId, String decision, CountDownLatch ready, CountDownLatch go, ReentrantLock lock)
            throws Exception {
        ready.countDown();
        go.await();
        try {
            service.decideActionRequestApproval(
                    actorId, orgId, connId, reqId,
                    new InfrastructureActionApprovalDecisionRequest(decision, "Concurrent test")
            );
            return HttpStatus.OK;
        } catch (ResponseStatusException ex) {
            return HttpStatus.valueOf(ex.getStatusCode().value());
        } finally {
            if (lock.isHeldByCurrentThread()) {
                lock.unlock();
            }
        }
    }

    private InfrastructureActionRequest plannedRequest(
            InfrastructureActionType actionType,
            OrganizationRole minApproverRole,
            boolean approvalRequired,
            InfrastructureActionApprovalStatus approvalStatus) {
        InfrastructureActionRequest r = new InfrastructureActionRequest();
        r.setId(UUID.randomUUID());
        r.setOrganizationId(orgId);
        r.setCloudConnectionId(connId);
        r.setTargetResourceId(UUID.randomUUID());
        r.setTargetExternalResourceId("res-01");
        r.setTargetResourceType("EC2_INSTANCE");
        r.setActionType(actionType);
        r.setRequestedByUserId(requesterId);
        r.setPlanStatus(InfrastructureActionStatus.VALIDATED_DRY_RUN);
        r.setLifecycleStatus(InfrastructureActionLifecycleStatus.PLANNED);
        r.setDryRun(true);
        r.setExecutionSupported(false);
        r.setApprovalRequired(approvalRequired);
        r.setApprovalStatus(approvalStatus);
        r.setMinimumApproverRole(minApproverRole);
        r.setMinimumExecutorRole(OrganizationRole.ADMIN);
        r.setSelfApprovalProhibited(true);
        r.setSummary("Summary");
        r.setCreatedAt(OffsetDateTime.now().minusMinutes(5));
        r.setUpdatedAt(OffsetDateTime.now().minusMinutes(5));
        return r;
    }
}
