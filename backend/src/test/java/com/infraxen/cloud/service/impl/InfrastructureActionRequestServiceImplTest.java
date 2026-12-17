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
import com.infraxen.cloud.dto.InfrastructureActionAuditEventResponse;
import com.infraxen.cloud.dto.InfrastructureActionDryRunRequest;
import com.infraxen.cloud.dto.InfrastructureActionRequestResponse;
import com.infraxen.cloud.dto.PagedResponse;
import com.infraxen.cloud.entity.CloudConnection;
import com.infraxen.cloud.entity.CloudResource;
import com.infraxen.cloud.entity.InfrastructureActionAuditEvent;
import com.infraxen.cloud.entity.InfrastructureActionRequest;
import com.infraxen.cloud.repository.CloudConnectionRepository;
import com.infraxen.cloud.repository.CloudResourceRelationshipRepository;
import com.infraxen.cloud.repository.CloudResourceRepository;
import com.infraxen.cloud.repository.InfrastructureActionAuditEventRepository;
import com.infraxen.cloud.repository.InfrastructureActionRequestRepository;
import com.infraxen.common.exception.ResourceNotFoundException;
import com.infraxen.organization.entity.OrganizationRole;
import com.infraxen.organization.service.OrganizationAuthorizationService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.time.OffsetDateTime;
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
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class InfrastructureActionRequestServiceImplTest {

    private OrganizationAuthorizationService authorizationService;
    private CloudConnectionRepository cloudConnectionRepository;
    private CloudResourceRepository cloudResourceRepository;
    private CloudResourceRelationshipRepository relationshipRepository;
    private InfrastructureActionRequestRepository actionRequestRepository;
    private InfrastructureActionAuditEventRepository auditEventRepository;
    private InfrastructureActionRequestServiceImpl service;

    private final UUID userId = UUID.randomUUID();
    private final UUID orgId = UUID.randomUUID();
    private final UUID connId = UUID.randomUUID();
    private final UUID resourceId = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        authorizationService = mock(OrganizationAuthorizationService.class);
        cloudConnectionRepository = mock(CloudConnectionRepository.class);
        cloudResourceRepository = mock(CloudResourceRepository.class);
        relationshipRepository = mock(CloudResourceRelationshipRepository.class);
        actionRequestRepository = mock(InfrastructureActionRequestRepository.class);
        auditEventRepository = mock(InfrastructureActionAuditEventRepository.class);

        InfrastructureActionApprovalPolicy policy = new InfrastructureActionApprovalPolicy();
        service = new InfrastructureActionRequestServiceImpl(
                authorizationService,
                cloudConnectionRepository,
                cloudResourceRepository,
                relationshipRepository,
                new InfrastructureActionRegistry(),
                new InfrastructureActionDryRunEngine(policy),
                policy,
                new InfrastructureActionParameterSanitizer(),
                actionRequestRepository,
                auditEventRepository
        );
    }

    @Test
    void createActionRequest_validPlanPersistsPlannedRequestAndInitialAuditAtomically() {
        CloudConnection conn = connection(orgId, connId);
        CloudResource sg = resource(connId, "SECURITY_GROUP", "sg-123", "web-sg", "ACTIVE", Map.of());

        when(cloudConnectionRepository.findByIdAndOrganizationId(connId, orgId)).thenReturn(Optional.of(conn));
        when(cloudResourceRepository.findByIdAndCloudConnectionId(resourceId, connId)).thenReturn(Optional.of(sg));
        when(relationshipRepository.findAllByOrganizationIdAndCloudConnectionId(orgId, connId)).thenReturn(List.of());
        when(actionRequestRepository.save(any())).thenAnswer(inv -> {
            InfrastructureActionRequest r = inv.getArgument(0);
            r.setId(UUID.randomUUID());
            return r;
        });
        when(auditEventRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        InfrastructureActionRequestResponse response = service.createActionRequest(
                userId, orgId, connId,
                new InfrastructureActionDryRunRequest(
                        "MODIFY_SECURITY_GROUP_INGRESS",
                        resourceId,
                        "Tighten SSH rule",
                        Map.of("ruleAction", "RESTRICT", "cidr", "10.0.0.0/24", "protocol", "tcp", "portRange", "22")
                )
        );

        assertEquals(InfrastructureActionLifecycleStatus.PLANNED, response.lifecycleStatus());
        assertEquals(InfrastructureActionStatus.VALIDATED_DRY_RUN, response.planStatus());
        assertEquals(InfrastructureActionApprovalStatus.REQUIRED, response.approvalStatus());
        assertTrue(response.approvalRequired());
        assertTrue(response.dryRun());
        assertFalse(response.executionSupported());
        assertEquals(userId, response.requestedByUserId());
        assertEquals("10.0.0.0/24", response.sanitizedParameters().get("cidr"));

        verify(authorizationService).requireRole(userId, orgId, OrganizationRole.ADMIN);
        verify(actionRequestRepository).save(any());
        verify(auditEventRepository).save(any());
    }

    @Test
    void createActionRequest_invalidOrPreconditionFailedPlanDoesNotPersistAnything() {
        CloudConnection conn = connection(orgId, connId);
        CloudResource stoppedEc2 = resource(connId, "EC2_INSTANCE", "i-1", "web", "ACTIVE", Map.of("state", "stopped"));
        CloudResource sg = resource(connId, "SECURITY_GROUP", "sg-1", "sg", "ACTIVE", Map.of());

        when(cloudConnectionRepository.findByIdAndOrganizationId(connId, orgId)).thenReturn(Optional.of(conn));
        when(relationshipRepository.findAllByOrganizationIdAndCloudConnectionId(orgId, connId)).thenReturn(List.of());

        // Precondition failed (STOP on already stopped EC2) -> 409, zero writes
        when(cloudResourceRepository.findByIdAndCloudConnectionId(resourceId, connId)).thenReturn(Optional.of(stoppedEc2));
        assertThrows(ResponseStatusException.class, () -> service.createActionRequest(
                userId, orgId, connId,
                new InfrastructureActionDryRunRequest("STOP_EC2_INSTANCE", resourceId, null, Map.of())
        ));

        // Invalid parameters (ICMP with 80-443) -> 400, zero writes
        when(cloudResourceRepository.findByIdAndCloudConnectionId(resourceId, connId)).thenReturn(Optional.of(sg));
        assertThrows(ResponseStatusException.class, () -> service.createActionRequest(
                userId, orgId, connId,
                new InfrastructureActionDryRunRequest(
                        "MODIFY_SECURITY_GROUP_INGRESS", resourceId, null,
                        Map.of("ruleAction", "ALLOW", "cidr", "10.0.0.0/24", "protocol", "icmp", "portRange", "80-443")
                )
        ));

        verifyNoInteractions(actionRequestRepository, auditEventRepository);
    }

    @Test
    void retrievalAndCancellation_enforceTenantIsolationChronologicalAuditAndStateTransitions() {
        UUID reqId = UUID.randomUUID();
        InfrastructureActionRequest planned = new InfrastructureActionRequest();
        planned.setId(reqId);
        planned.setOrganizationId(orgId);
        planned.setCloudConnectionId(connId);
        planned.setTargetResourceId(resourceId);
        planned.setTargetExternalResourceId("i-0123");
        planned.setTargetResourceType("EC2_INSTANCE");
        planned.setActionType(InfrastructureActionType.STOP_EC2_INSTANCE);
        planned.setRequestedByUserId(userId);
        planned.setPlanStatus(InfrastructureActionStatus.VALIDATED_DRY_RUN);
        planned.setLifecycleStatus(InfrastructureActionLifecycleStatus.PLANNED);
        planned.setApprovalRequired(true);
        planned.setApprovalStatus(InfrastructureActionApprovalStatus.REQUIRED);
        planned.setMinimumApproverRole(OrganizationRole.ADMIN);
        planned.setMinimumExecutorRole(OrganizationRole.ADMIN);
        planned.setSummary("Summary");
        planned.setCreatedAt(OffsetDateTime.now().minusMinutes(5));
        planned.setUpdatedAt(OffsetDateTime.now().minusMinutes(5));

        when(actionRequestRepository.findByIdAndOrganizationIdAndCloudConnectionId(reqId, orgId, connId))
                .thenReturn(Optional.of(planned));
        when(actionRequestRepository.findByIdAndOrganizationIdAndCloudConnectionIdForUpdate(reqId, orgId, connId))
                .thenReturn(Optional.of(planned));
        when(actionRequestRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(auditEventRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        // Retrieval returns safe DTO
        InfrastructureActionRequestResponse fetched = service.getActionRequest(userId, orgId, connId, reqId);
        assertEquals(reqId, fetched.requestId());
        assertFalse(fetched.executionSupported());
        verify(authorizationService).requireMembership(userId, orgId);

        // Audit history is chronological
        InfrastructureActionAuditEvent evt1 = new InfrastructureActionAuditEvent();
        evt1.setId(UUID.randomUUID());
        evt1.setOrganizationId(orgId);
        evt1.setActionRequestId(reqId);
        evt1.setActorUserId(userId);
        evt1.setEventType(InfrastructureActionAuditEventType.ACTION_REQUEST_CREATED);
        evt1.setPreviousState(null);
        evt1.setNewState("PLANNED");
        evt1.setCreatedAt(OffsetDateTime.now().minusMinutes(5));

        when(auditEventRepository.findAllByOrganizationIdAndActionRequestIdOrderByCreatedAtAsc(
                eq(orgId), eq(reqId), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(evt1)));

        PagedResponse<InfrastructureActionAuditEventResponse> auditPage =
                service.getActionRequestAudit(userId, orgId, connId, reqId, 0, 20);
        assertEquals(1, auditPage.content().size());
        assertNull(auditPage.content().get(0).previousState());
        assertEquals("PLANNED", auditPage.content().get(0).newState());

        // Cancel transitions PLANNED -> CANCELLED via ForUpdate lock and appends audit event without touching prior events
        InfrastructureActionRequestResponse cancelled = service.cancelActionRequest(userId, orgId, connId, reqId);
        assertEquals(InfrastructureActionLifecycleStatus.CANCELLED, cancelled.lifecycleStatus());
        verify(actionRequestRepository).findByIdAndOrganizationIdAndCloudConnectionIdForUpdate(reqId, orgId, connId);
        verify(auditEventRepository).save(any());
        verify(auditEventRepository, never()).delete(any());

        // Repeated cancellation fails deterministically with 409 without appending another event
        ResponseStatusException conflict = assertThrows(ResponseStatusException.class,
                () -> service.cancelActionRequest(userId, orgId, connId, reqId));
        assertEquals(HttpStatus.CONFLICT, conflict.getStatusCode());
        verify(auditEventRepository).save(any());

        // Expired PLANNED request cannot be cancelled -> 409 without appending an event
        UUID expiredReqId = UUID.randomUUID();
        InfrastructureActionRequest expiredPlanned = new InfrastructureActionRequest();
        expiredPlanned.setId(expiredReqId);
        expiredPlanned.setOrganizationId(orgId);
        expiredPlanned.setCloudConnectionId(connId);
        expiredPlanned.setActionType(InfrastructureActionType.STOP_EC2_INSTANCE);
        expiredPlanned.setLifecycleStatus(InfrastructureActionLifecycleStatus.PLANNED);
        expiredPlanned.setExpiresAt(OffsetDateTime.now().minusMinutes(1));
        when(actionRequestRepository.findByIdAndOrganizationIdAndCloudConnectionIdForUpdate(expiredReqId, orgId, connId))
                .thenReturn(Optional.of(expiredPlanned));

        ResponseStatusException expiredConflict = assertThrows(ResponseStatusException.class,
                () -> service.cancelActionRequest(userId, orgId, connId, expiredReqId));
        assertEquals(HttpStatus.CONFLICT, expiredConflict.getStatusCode());
        verify(auditEventRepository).save(any());

        // Approved or rejected PLANNED request cannot be cancelled -> 409 without appending an event
        UUID approvedReqId = UUID.randomUUID();
        InfrastructureActionRequest approvedPlanned = new InfrastructureActionRequest();
        approvedPlanned.setId(approvedReqId);
        approvedPlanned.setOrganizationId(orgId);
        approvedPlanned.setCloudConnectionId(connId);
        approvedPlanned.setActionType(InfrastructureActionType.STOP_EC2_INSTANCE);
        approvedPlanned.setLifecycleStatus(InfrastructureActionLifecycleStatus.PLANNED);
        approvedPlanned.setApprovalStatus(InfrastructureActionApprovalStatus.APPROVED);
        when(actionRequestRepository.findByIdAndOrganizationIdAndCloudConnectionIdForUpdate(approvedReqId, orgId, connId))
                .thenReturn(Optional.of(approvedPlanned));

        ResponseStatusException approvedCancelConflict = assertThrows(ResponseStatusException.class,
                () -> service.cancelActionRequest(userId, orgId, connId, approvedReqId));
        assertEquals(HttpStatus.CONFLICT, approvedCancelConflict.getStatusCode());
        verify(auditEventRepository).save(any());

        UUID rejectedReqId = UUID.randomUUID();
        InfrastructureActionRequest rejectedPlanned = new InfrastructureActionRequest();
        rejectedPlanned.setId(rejectedReqId);
        rejectedPlanned.setOrganizationId(orgId);
        rejectedPlanned.setCloudConnectionId(connId);
        rejectedPlanned.setActionType(InfrastructureActionType.STOP_EC2_INSTANCE);
        rejectedPlanned.setLifecycleStatus(InfrastructureActionLifecycleStatus.PLANNED);
        rejectedPlanned.setApprovalStatus(InfrastructureActionApprovalStatus.REJECTED);
        when(actionRequestRepository.findByIdAndOrganizationIdAndCloudConnectionIdForUpdate(rejectedReqId, orgId, connId))
                .thenReturn(Optional.of(rejectedPlanned));

        ResponseStatusException rejectedCancelConflict = assertThrows(ResponseStatusException.class,
                () -> service.cancelActionRequest(userId, orgId, connId, rejectedReqId));
        assertEquals(HttpStatus.CONFLICT, rejectedCancelConflict.getStatusCode());
        verify(auditEventRepository).save(any());

        // Cross-org / missing request -> 404
        UUID otherReqId = UUID.randomUUID();
        when(actionRequestRepository.findByIdAndOrganizationIdAndCloudConnectionId(otherReqId, orgId, connId))
                .thenReturn(Optional.empty());
        assertThrows(ResourceNotFoundException.class,
                () -> service.getActionRequest(userId, orgId, connId, otherReqId));

        // Non-member rejected
        UUID otherOrgId = UUID.randomUUID();
        doThrow(new ResponseStatusException(HttpStatus.FORBIDDEN, "Not a member"))
                .when(authorizationService).requireRole(userId, otherOrgId, OrganizationRole.ADMIN);
        assertThrows(ResponseStatusException.class, () -> service.createActionRequest(
                userId, otherOrgId, connId,
                new InfrastructureActionDryRunRequest("STOP_EC2_INSTANCE", resourceId, null, Map.of())
        ));
    }

    @Test
    void cancelActionRequest_serializedLockPreventsDuplicateCancellationEvents() throws Exception {
        UUID reqId = UUID.randomUUID();
        InfrastructureActionRequest sharedRow = new InfrastructureActionRequest();
        sharedRow.setId(reqId);
        sharedRow.setOrganizationId(orgId);
        sharedRow.setCloudConnectionId(connId);
        sharedRow.setTargetResourceId(resourceId);
        sharedRow.setTargetExternalResourceId("i-0123");
        sharedRow.setTargetResourceType("EC2_INSTANCE");
        sharedRow.setActionType(InfrastructureActionType.STOP_EC2_INSTANCE);
        sharedRow.setRequestedByUserId(userId);
        sharedRow.setPlanStatus(InfrastructureActionStatus.VALIDATED_DRY_RUN);
        sharedRow.setLifecycleStatus(InfrastructureActionLifecycleStatus.PLANNED);
        sharedRow.setApprovalRequired(true);
        sharedRow.setApprovalStatus(InfrastructureActionApprovalStatus.REQUIRED);
        sharedRow.setMinimumApproverRole(OrganizationRole.ADMIN);
        sharedRow.setMinimumExecutorRole(OrganizationRole.ADMIN);
        sharedRow.setSummary("Summary");
        sharedRow.setCreatedAt(OffsetDateTime.now().minusMinutes(5));
        sharedRow.setUpdatedAt(OffsetDateTime.now().minusMinutes(5));

        ReentrantLock simulatedRowLock = new ReentrantLock();
        AtomicInteger auditSaves = new AtomicInteger();

        when(actionRequestRepository.findByIdAndOrganizationIdAndCloudConnectionIdForUpdate(reqId, orgId, connId))
                .thenAnswer(inv -> {
                    simulatedRowLock.lock();
                    return Optional.of(sharedRow);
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
            Future<HttpStatus> f1 = pool.submit(() -> runCancel(reqId, ready, go, simulatedRowLock));
            Future<HttpStatus> f2 = pool.submit(() -> runCancel(reqId, ready, go, simulatedRowLock));
            ready.await();
            go.countDown();

            List<HttpStatus> statuses = List.of(f1.get(), f2.get());
            assertTrue(statuses.contains(HttpStatus.OK));
            assertTrue(statuses.contains(HttpStatus.CONFLICT));
            assertEquals(1, auditSaves.get());
        } finally {
            pool.shutdownNow();
        }
    }

    private HttpStatus runCancel(
            UUID reqId, CountDownLatch ready, CountDownLatch go, ReentrantLock simulatedRowLock) throws Exception {
        ready.countDown();
        go.await();
        try {
            service.cancelActionRequest(userId, orgId, connId, reqId);
            return HttpStatus.OK;
        } catch (ResponseStatusException ex) {
            return HttpStatus.valueOf(ex.getStatusCode().value());
        } finally {
            if (simulatedRowLock.isHeldByCurrentThread()) {
                simulatedRowLock.unlock();
            }
        }
    }

    private CloudConnection connection(UUID org, UUID id) {
        CloudConnection c = new CloudConnection();
        c.setId(id);
        c.setOrganizationId(org);
        c.setConnectionName("AWS Lab");
        c.setProvider("AWS");
        c.setRegion("ap-south-1");
        c.setSyncStatus("SUCCESS");
        c.setLastSuccessfulSyncAt(OffsetDateTime.now().minusMinutes(5));
        return c;
    }

    private CloudResource resource(
            UUID connectionId, String type, String externalId, String name, String lifecycle, Map<String, Object> details) {
        CloudResource r = new CloudResource();
        r.setId(resourceId);
        r.setCloudConnectionId(connectionId);
        r.setProvider("AWS");
        r.setResourceType(type);
        r.setExternalResourceId(externalId);
        r.setResourceName(name);
        r.setRegion("ap-south-1");
        r.setLifecycleStatus(lifecycle);
        r.setDetails(details);
        return r;
    }

    @Test
    void getActionRequests_enforcesMembershipFiltersSortBoundsAndTenancy() {
        UUID reqId = UUID.randomUUID();
        InfrastructureActionRequest entity = new InfrastructureActionRequest();
        entity.setId(reqId);
        entity.setOrganizationId(orgId);
        entity.setCloudConnectionId(connId);
        entity.setTargetResourceId(resourceId);
        entity.setTargetExternalResourceId("i-0abc");
        entity.setTargetResourceType("EC2_INSTANCE");
        entity.setActionType(InfrastructureActionType.STOP_EC2_INSTANCE);
        entity.setRequestedByUserId(userId);
        entity.setPlanStatus(InfrastructureActionStatus.VALIDATED_DRY_RUN);
        entity.setLifecycleStatus(InfrastructureActionLifecycleStatus.PLANNED);
        entity.setApprovalRequired(true);
        entity.setApprovalStatus(InfrastructureActionApprovalStatus.REQUIRED);
        entity.setMinimumApproverRole(OrganizationRole.ADMIN);
        entity.setMinimumExecutorRole(OrganizationRole.ADMIN);
        entity.setSelfApprovalProhibited(true);
        entity.setDestructive(false);
        entity.setDisruptive(true);
        entity.setSecuritySensitive(false);
        entity.setSummary("Stop EC2 instance [DRY-RUN ONLY]");
        entity.setApprovalReason("Approval required");
        entity.setCreatedAt(OffsetDateTime.now());
        entity.setUpdatedAt(OffsetDateTime.now());

        when(cloudConnectionRepository.findByIdAndOrganizationId(connId, orgId))
                .thenReturn(Optional.of(connection(orgId, connId)));
        when(actionRequestRepository.findByOrganizationIdAndFilters(
                eq(orgId),
                eq(connId),
                eq(InfrastructureActionApprovalStatus.REQUIRED),
                eq(InfrastructureActionLifecycleStatus.PLANNED),
                eq(InfrastructureActionType.STOP_EC2_INSTANCE),
                any(Pageable.class)
        )).thenReturn(new PageImpl<>(List.of(entity)));

        PagedResponse<InfrastructureActionRequestResponse> response = service.getActionRequests(
                userId,
                orgId,
                connId,
                "required",
                "planned",
                "stop_ec2_instance",
                -2,
                500,
                "updatedAt",
                "asc"
        );

        verify(authorizationService).requireMembership(userId, orgId);
        ArgumentCaptor<Pageable> pageableCaptor = ArgumentCaptor.forClass(Pageable.class);
        verify(actionRequestRepository).findByOrganizationIdAndFilters(
                eq(orgId),
                eq(connId),
                eq(InfrastructureActionApprovalStatus.REQUIRED),
                eq(InfrastructureActionLifecycleStatus.PLANNED),
                eq(InfrastructureActionType.STOP_EC2_INSTANCE),
                pageableCaptor.capture()
        );
        assertEquals(0, pageableCaptor.getValue().getPageNumber());
        assertEquals(100, pageableCaptor.getValue().getPageSize());
        assertEquals(1, response.content().size());
        assertEquals(reqId, response.content().get(0).requestId());
        assertTrue(response.content().get(0).dryRun());
        assertFalse(response.content().get(0).executionSupported());

        // Cross-org cloudConnectionId -> 404 ResourceNotFoundException
        UUID foreignConn = UUID.randomUUID();
        when(cloudConnectionRepository.findByIdAndOrganizationId(foreignConn, orgId))
                .thenReturn(Optional.empty());
        assertThrows(ResourceNotFoundException.class, () ->
                service.getActionRequests(userId, orgId, foreignConn, null, null, null, 0, 20, "createdAt", "desc")
        );

        // Invalid filter/sort parameters -> 400 BAD_REQUEST
        ResponseStatusException badApproval = assertThrows(ResponseStatusException.class, () ->
                service.getActionRequests(userId, orgId, null, "NOT_A_STATUS", null, null, 0, 20, "createdAt", "desc")
        );
        assertEquals(HttpStatus.BAD_REQUEST, badApproval.getStatusCode());

        ResponseStatusException badSort = assertThrows(ResponseStatusException.class, () ->
                service.getActionRequests(userId, orgId, null, null, null, null, 0, 20, "sanitizedParameters", "desc")
        );
        assertEquals(HttpStatus.BAD_REQUEST, badSort.getStatusCode());

        ResponseStatusException badDir = assertThrows(ResponseStatusException.class, () ->
                service.getActionRequests(userId, orgId, null, null, null, null, 0, 20, "createdAt", "sideways")
        );
        assertEquals(HttpStatus.BAD_REQUEST, badDir.getStatusCode());

        // Non-member -> 403 FORBIDDEN
        doThrow(new ResponseStatusException(HttpStatus.FORBIDDEN, "Not a member"))
                .when(authorizationService).requireMembership(userId, orgId);
        ResponseStatusException forbidden = assertThrows(ResponseStatusException.class, () ->
                service.getActionRequests(userId, orgId, null, null, null, null, 0, 20, "createdAt", "desc")
        );
        assertEquals(HttpStatus.FORBIDDEN, forbidden.getStatusCode());
    }
}
