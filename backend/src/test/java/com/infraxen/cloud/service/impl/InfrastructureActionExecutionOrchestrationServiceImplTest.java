package com.infraxen.cloud.service.impl;

import com.infraxen.cloud.actions.ExecutionRevalidationResult;
import com.infraxen.cloud.actions.ExecutionRevalidationStatus;
import com.infraxen.cloud.actions.InfrastructureActionApprovalPolicy;
import com.infraxen.cloud.actions.InfrastructureActionApprovalStatus;
import com.infraxen.cloud.actions.InfrastructureActionExecutionProperties;
import com.infraxen.cloud.actions.InfrastructureActionExecutionStatus;
import com.infraxen.cloud.actions.InfrastructureActionFreshnessRevalidator;
import com.infraxen.cloud.actions.InfrastructureActionLifecycleStatus;
import com.infraxen.cloud.actions.InfrastructureActionParameterSanitizer;
import com.infraxen.cloud.actions.InfrastructureActionRegistry;
import com.infraxen.cloud.actions.InfrastructureActionStatus;
import com.infraxen.cloud.actions.InfrastructureActionType;
import com.infraxen.cloud.dto.InfrastructureActionExecutionRequest;
import com.infraxen.cloud.dto.InfrastructureActionExecutionResponse;
import com.infraxen.cloud.dto.PagedResponse;
import com.infraxen.cloud.entity.CloudConnection;
import com.infraxen.cloud.entity.CloudResource;
import com.infraxen.cloud.entity.InfrastructureActionExecution;
import com.infraxen.cloud.entity.InfrastructureActionRequest;
import com.infraxen.cloud.messaging.ActionExecutionDispatchService;
import com.infraxen.cloud.repository.CloudConnectionRepository;
import com.infraxen.cloud.repository.CloudResourceRelationshipRepository;
import com.infraxen.cloud.repository.CloudResourceRepository;
import com.infraxen.cloud.repository.InfrastructureActionExecutionRepository;
import com.infraxen.cloud.repository.InfrastructureActionRequestRepository;
import com.infraxen.cloud.service.InfrastructureActionExecutionPersistenceService;
import com.infraxen.common.exception.ResourceNotFoundException;
import com.infraxen.organization.entity.OrganizationRole;
import com.infraxen.organization.security.OrganizationContext;
import com.infraxen.organization.service.OrganizationAuthorizationService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class InfrastructureActionExecutionOrchestrationServiceImplTest {

    private OrganizationAuthorizationService authorizationService;
    private InfrastructureActionRequestRepository actionRequestRepository;
    private InfrastructureActionExecutionRepository executionRepository;
    private CloudConnectionRepository cloudConnectionRepository;
    private CloudResourceRepository cloudResourceRepository;
    private CloudResourceRelationshipRepository relationshipRepository;
    private InfrastructureActionExecutionProperties executionProperties;
    private InfrastructureActionFreshnessRevalidator freshnessRevalidator;
    private InfrastructureActionExecutionPersistenceService persistenceService;
    private ActionExecutionDispatchService dispatchService;
    private ActionExecutionReconciliationService reconciliationService;
    private InfrastructureActionExecutionOrchestrationServiceImpl service;

    private final UUID adminUserId = UUID.randomUUID();
    private final UUID requesterUserId = UUID.randomUUID();
    private final UUID approverUserId = UUID.randomUUID();
    private final UUID orgId = UUID.randomUUID();
    private final UUID connId = UUID.randomUUID();
    private final UUID requestId = UUID.randomUUID();
    private final UUID resourceId = UUID.randomUUID();
    private final UUID executionId = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        authorizationService = mock(OrganizationAuthorizationService.class);
        actionRequestRepository = mock(InfrastructureActionRequestRepository.class);
        executionRepository = mock(InfrastructureActionExecutionRepository.class);
        cloudConnectionRepository = mock(CloudConnectionRepository.class);
        cloudResourceRepository = mock(CloudResourceRepository.class);
        relationshipRepository = mock(CloudResourceRelationshipRepository.class);
        executionProperties = new InfrastructureActionExecutionProperties();
        executionProperties.setEnabled(true);
        executionProperties.setAllowedActionTypes(Set.of(InfrastructureActionType.START_EC2_INSTANCE));
        freshnessRevalidator = mock(InfrastructureActionFreshnessRevalidator.class);
        persistenceService = mock(InfrastructureActionExecutionPersistenceService.class);
        dispatchService = mock(ActionExecutionDispatchService.class);
        reconciliationService = mock(ActionExecutionReconciliationService.class);

        TransactionTemplate txTemplate = new TransactionTemplate() {
            @Override
            public <T> T execute(TransactionCallback<T> action) {
                return action.doInTransaction(new SimpleTransactionStatus());
            }
        };

        service = new InfrastructureActionExecutionOrchestrationServiceImpl(
                authorizationService,
                actionRequestRepository,
                executionRepository,
                cloudConnectionRepository,
                cloudResourceRepository,
                relationshipRepository,
                new InfrastructureActionRegistry(),
                new InfrastructureActionApprovalPolicy(),
                executionProperties,
                new InfrastructureActionParameterSanitizer(),
                freshnessRevalidator,
                persistenceService,
                dispatchService,
                reconciliationService,
                txTemplate
        );
    }

    @Test
    void triggerExecutionRejectsMemberRoleWithForbidden() {
        when(authorizationService.requireRole(adminUserId, orgId, OrganizationRole.ADMIN))
                .thenThrow(new ResponseStatusException(HttpStatus.FORBIDDEN, "Insufficient role"));

        ResponseStatusException ex = assertThrows(
                ResponseStatusException.class,
                () -> service.triggerExecution(
                        adminUserId,
                        orgId,
                        requestId,
                        "idem-1",
                        new InfrastructureActionExecutionRequest(true, "i-123", "run")
                )
        );
        assertEquals(HttpStatus.FORBIDDEN, ex.getStatusCode());
        verifyNoInteractions(persistenceService, dispatchService);
    }

    @Test
    void triggerExecutionRejectsAdminForOwnerOnlyAction() {
        executionProperties.setAllowedActionTypes(Set.of(
                InfrastructureActionType.START_EC2_INSTANCE,
                InfrastructureActionType.DELETE_EBS_VOLUME
        ));
        org.mockito.Mockito.doReturn(new OrganizationContext(adminUserId, orgId, OrganizationRole.ADMIN))
                .when(authorizationService)
                .requireRole(adminUserId, orgId, OrganizationRole.ADMIN);

        InfrastructureActionRequest req = approvedRequest(InfrastructureActionType.DELETE_EBS_VOLUME);
        req.setTargetResourceType("EBS_VOLUME");
        req.setTargetExternalResourceId("vol-123");
        req.setMinimumExecutorRole(OrganizationRole.OWNER);
        when(actionRequestRepository.findByIdAndOrganizationIdForUpdate(requestId, orgId))
                .thenReturn(Optional.of(req));

        ResponseStatusException ex = assertThrows(
                ResponseStatusException.class,
                () -> service.triggerExecution(
                        adminUserId,
                        orgId,
                        requestId,
                        "idem-owner",
                        new InfrastructureActionExecutionRequest(true, "vol-123", "cleanup")
                )
        );
        assertEquals(HttpStatus.FORBIDDEN, ex.getStatusCode());
        verifyNoInteractions(persistenceService, dispatchService);
    }

    @Test
    void triggerExecutionReturnsNotFoundForCrossOrganizationRequest() {
        when(authorizationService.requireRole(adminUserId, orgId, OrganizationRole.ADMIN))
                .thenReturn(new OrganizationContext(adminUserId, orgId, OrganizationRole.OWNER));
        when(actionRequestRepository.findByIdAndOrganizationIdForUpdate(requestId, orgId))
                .thenReturn(Optional.empty());

        assertThrows(
                ResourceNotFoundException.class,
                () -> service.triggerExecution(
                        adminUserId,
                        orgId,
                        requestId,
                        "idem-xorg",
                        new InfrastructureActionExecutionRequest(true, "i-123", null)
                )
        );
        verifyNoInteractions(persistenceService, dispatchService);
    }

    @Test
    void triggerExecutionFailsClosedWhenExecutionDisabled() {
        executionProperties.setEnabled(false);
        when(authorizationService.requireRole(adminUserId, orgId, OrganizationRole.ADMIN))
                .thenReturn(new OrganizationContext(adminUserId, orgId, OrganizationRole.OWNER));
        when(actionRequestRepository.findByIdAndOrganizationIdForUpdate(requestId, orgId))
                .thenReturn(Optional.of(approvedRequest(InfrastructureActionType.START_EC2_INSTANCE)));

        ResponseStatusException ex = assertThrows(
                ResponseStatusException.class,
                () -> service.triggerExecution(
                        adminUserId,
                        orgId,
                        requestId,
                        "idem-disabled",
                        new InfrastructureActionExecutionRequest(true, "i-0123456789abcdef0", null)
                )
        );
        assertEquals(HttpStatus.CONFLICT, ex.getStatusCode());
        verifyNoInteractions(persistenceService, dispatchService);
    }

    @Test
    void triggerExecutionFailsClosedWhenActionTypeNotInAllowlist() {
        executionProperties.setAllowedActionTypes(Set.of());
        when(authorizationService.requireRole(adminUserId, orgId, OrganizationRole.ADMIN))
                .thenReturn(new OrganizationContext(adminUserId, orgId, OrganizationRole.OWNER));
        when(actionRequestRepository.findByIdAndOrganizationIdForUpdate(requestId, orgId))
                .thenReturn(Optional.of(approvedRequest(InfrastructureActionType.START_EC2_INSTANCE)));

        ResponseStatusException ex = assertThrows(
                ResponseStatusException.class,
                () -> service.triggerExecution(
                        adminUserId,
                        orgId,
                        requestId,
                        "idem-allowlist",
                        new InfrastructureActionExecutionRequest(true, "i-0123456789abcdef0", null)
                )
        );
        assertEquals(HttpStatus.CONFLICT, ex.getStatusCode());
        verifyNoInteractions(persistenceService, dispatchService);
    }

    @Test
    void triggerExecutionRejectsUnapprovedOrExpiredOrTargetMismatchRequests() {
        when(authorizationService.requireRole(adminUserId, orgId, OrganizationRole.ADMIN))
                .thenReturn(new OrganizationContext(adminUserId, orgId, OrganizationRole.OWNER));

        InfrastructureActionRequest unapproved = approvedRequest(InfrastructureActionType.START_EC2_INSTANCE);
        unapproved.setApprovalStatus(InfrastructureActionApprovalStatus.PENDING);
        when(actionRequestRepository.findByIdAndOrganizationIdForUpdate(requestId, orgId))
                .thenReturn(Optional.of(unapproved));
        ResponseStatusException ex1 = assertThrows(
                ResponseStatusException.class,
                () -> service.triggerExecution(adminUserId, orgId, requestId, "idem-1",
                        new InfrastructureActionExecutionRequest(true, "i-0123456789abcdef0", null))
        );
        assertEquals(HttpStatus.CONFLICT, ex1.getStatusCode());

        InfrastructureActionRequest expired = approvedRequest(InfrastructureActionType.START_EC2_INSTANCE);
        expired.setExpiresAt(OffsetDateTime.now().minusMinutes(5));
        when(actionRequestRepository.findByIdAndOrganizationIdForUpdate(requestId, orgId))
                .thenReturn(Optional.of(expired));
        ResponseStatusException ex2 = assertThrows(
                ResponseStatusException.class,
                () -> service.triggerExecution(adminUserId, orgId, requestId, "idem-2",
                        new InfrastructureActionExecutionRequest(true, "i-0123456789abcdef0", null))
        );
        assertEquals(HttpStatus.CONFLICT, ex2.getStatusCode());

        InfrastructureActionRequest mismatch = approvedRequest(InfrastructureActionType.START_EC2_INSTANCE);
        when(actionRequestRepository.findByIdAndOrganizationIdForUpdate(requestId, orgId))
                .thenReturn(Optional.of(mismatch));
        ResponseStatusException ex3 = assertThrows(
                ResponseStatusException.class,
                () -> service.triggerExecution(adminUserId, orgId, requestId, "idem-3",
                        new InfrastructureActionExecutionRequest(true, "i-wrong", null))
        );
        assertEquals(HttpStatus.CONFLICT, ex3.getStatusCode());

        verifyNoInteractions(persistenceService, dispatchService);
    }

    @Test
    void triggerExecutionCommitsBeforeDispatchAndPreservesQueuedOnDispatchFailure() {
        setupValidExecutionDependencies();
        InfrastructureActionExecutionResponse queued = executionResponse(InfrastructureActionExecutionStatus.QUEUED);
        when(persistenceService.createQueuedExecution(eq(adminUserId), any(), any(), eq("idem-ok")))
                .thenReturn(queued);
        doThrow(new RuntimeException("RabbitMQ unavailable"))
                .when(dispatchService)
                .dispatchPendingExecution(orgId, connId, executionId);
        when(persistenceService.getExecution(orgId, connId, executionId))
                .thenReturn(queued);

        InfrastructureActionExecutionResponse result = service.triggerExecution(
                adminUserId,
                orgId,
                requestId,
                "idem-ok",
                new InfrastructureActionExecutionRequest(true, "i-0123456789abcdef0", "start instance")
        );

        assertNotNull(result);
        assertEquals(InfrastructureActionExecutionStatus.QUEUED, result.executionStatus());

        InOrder order = inOrder(persistenceService, dispatchService);
        order.verify(persistenceService).createQueuedExecution(eq(adminUserId), any(), any(), eq("idem-ok"));
        order.verify(dispatchService).dispatchPendingExecution(orgId, connId, executionId);
        order.verify(persistenceService).getExecution(orgId, connId, executionId);
    }

    @Test
    void triggerExecutionDoesNotDispatchWhenPersistenceFails() {
        setupValidExecutionDependencies();
        when(persistenceService.createQueuedExecution(eq(adminUserId), any(), any(), eq("idem-fail")))
                .thenThrow(new ResponseStatusException(HttpStatus.CONFLICT, "Active execution exists"));

        ResponseStatusException ex = assertThrows(
                ResponseStatusException.class,
                () -> service.triggerExecution(
                        adminUserId,
                        orgId,
                        requestId,
                        "idem-fail",
                        new InfrastructureActionExecutionRequest(true, "i-0123456789abcdef0", null)
                )
        );
        assertEquals(HttpStatus.CONFLICT, ex.getStatusCode());
        verifyNoInteractions(dispatchService);
    }

    @Test
    void getRequestExecutionsValidatesSortFieldAndCrossOrgRequest() {
        when(authorizationService.requireMembership(adminUserId, orgId))
                .thenReturn(new OrganizationContext(adminUserId, orgId, OrganizationRole.MEMBER));
        when(actionRequestRepository.findByIdAndOrganizationId(requestId, orgId))
                .thenReturn(Optional.of(approvedRequest(InfrastructureActionType.START_EC2_INSTANCE)));

        ResponseStatusException badSort = assertThrows(
                ResponseStatusException.class,
                () -> service.getRequestExecutions(adminUserId, orgId, requestId, 0, 20, "secretField", "desc")
        );
        assertEquals(HttpStatus.BAD_REQUEST, badSort.getStatusCode());

        InfrastructureActionExecution entity = new InfrastructureActionExecution();
        entity.setId(executionId);
        entity.setOrganizationId(orgId);
        entity.setCloudConnectionId(connId);
        entity.setActionRequestId(requestId);
        entity.setTriggeredByUserId(adminUserId);
        entity.setIdempotencyKey("idem-ok");
        entity.setActionType(InfrastructureActionType.START_EC2_INSTANCE);
        entity.setTargetResourceId(resourceId);
        entity.setTargetExternalResourceId("i-0123456789abcdef0");
        entity.setTargetResourceType("EC2_INSTANCE");
        entity.setExecutionStatus(InfrastructureActionExecutionStatus.QUEUED);
        entity.setAttemptCount(0);
        when(executionRepository.findAllByOrganizationIdAndActionRequestId(eq(orgId), eq(requestId), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(entity)));

        PagedResponse<InfrastructureActionExecutionResponse> page =
                service.getRequestExecutions(adminUserId, orgId, requestId, -1, 500, "createdAt", "desc");
        assertEquals(1, page.content().size());
        assertEquals(executionId, page.content().get(0).executionId());
    }

    @Test
    void reconcileExecutionRejectsNonUnknownAndDelegatesUnknownToTrustedService() {
        org.mockito.Mockito.doReturn(new OrganizationContext(adminUserId, orgId, OrganizationRole.ADMIN))
                .when(authorizationService)
                .requireRole(adminUserId, orgId, OrganizationRole.ADMIN);

        InfrastructureActionExecution succeeded = new InfrastructureActionExecution();
        succeeded.setId(executionId);
        succeeded.setOrganizationId(orgId);
        succeeded.setCloudConnectionId(connId);
        succeeded.setExecutionStatus(InfrastructureActionExecutionStatus.SUCCEEDED);
        when(executionRepository.findByIdAndOrganizationId(executionId, orgId))
                .thenReturn(Optional.of(succeeded));

        ResponseStatusException conflict = assertThrows(
                ResponseStatusException.class,
                () -> service.reconcileExecution(adminUserId, orgId, executionId)
        );
        assertEquals(HttpStatus.CONFLICT, conflict.getStatusCode());
        verifyNoInteractions(reconciliationService);

        InfrastructureActionExecution unknown = new InfrastructureActionExecution();
        unknown.setId(executionId);
        unknown.setOrganizationId(orgId);
        unknown.setCloudConnectionId(connId);
        unknown.setExecutionStatus(InfrastructureActionExecutionStatus.UNKNOWN);
        when(executionRepository.findByIdAndOrganizationId(executionId, orgId))
                .thenReturn(Optional.of(unknown));

        InfrastructureActionExecutionResponse reconciled =
                executionResponse(InfrastructureActionExecutionStatus.SUCCEEDED);
        when(reconciliationService.reconcileUnknownExecutionWithAwsVerification(adminUserId, orgId, connId, executionId))
                .thenReturn(reconciled);

        InfrastructureActionExecutionResponse result =
                service.reconcileExecution(adminUserId, orgId, executionId);
        assertEquals(InfrastructureActionExecutionStatus.SUCCEEDED, result.executionStatus());
        verify(reconciliationService).reconcileUnknownExecutionWithAwsVerification(adminUserId, orgId, connId, executionId);
    }

    @Test
    void reconcileExecutionRejectsMemberWithForbiddenAndCrossOrgWithNotFound() {
        when(authorizationService.requireRole(adminUserId, orgId, OrganizationRole.ADMIN))
                .thenThrow(new ResponseStatusException(HttpStatus.FORBIDDEN, "Insufficient organization role"));

        ResponseStatusException forbidden = assertThrows(
                ResponseStatusException.class,
                () -> service.reconcileExecution(adminUserId, orgId, executionId)
        );
        assertEquals(HttpStatus.FORBIDDEN, forbidden.getStatusCode());
        verifyNoInteractions(reconciliationService);

        org.mockito.Mockito.doReturn(new OrganizationContext(adminUserId, orgId, OrganizationRole.ADMIN))
                .when(authorizationService)
                .requireRole(adminUserId, orgId, OrganizationRole.ADMIN);
        when(executionRepository.findByIdAndOrganizationId(executionId, orgId))
                .thenReturn(Optional.empty());

        assertThrows(
                ResourceNotFoundException.class,
                () -> service.reconcileExecution(adminUserId, orgId, executionId)
        );
        verifyNoInteractions(reconciliationService);
    }

    @Test
    void triggerExecutionIdempotentReplayDispatchesOnlyWhenQueued() {
        setupValidExecutionDependencies();

        InfrastructureActionExecutionResponse existingQueued = executionResponse(InfrastructureActionExecutionStatus.QUEUED);
        when(persistenceService.createQueuedExecution(eq(adminUserId), any(), any(), eq("idem-queued")))
                .thenReturn(existingQueued);
        when(persistenceService.getExecution(orgId, connId, executionId))
                .thenReturn(existingQueued);

        InfrastructureActionExecutionResponse queuedResult = service.triggerExecution(
                adminUserId, orgId, requestId, "idem-queued",
                new InfrastructureActionExecutionRequest(true, "i-0123456789abcdef0", null)
        );
        assertEquals(InfrastructureActionExecutionStatus.QUEUED, queuedResult.executionStatus());
        verify(dispatchService).dispatchPendingExecution(orgId, connId, executionId);

        org.mockito.Mockito.reset(dispatchService);

        for (InfrastructureActionExecutionStatus nonQueuedStatus : List.of(
                InfrastructureActionExecutionStatus.RUNNING,
                InfrastructureActionExecutionStatus.SUCCEEDED,
                InfrastructureActionExecutionStatus.UNKNOWN)) {
            InfrastructureActionExecutionResponse existing = executionResponse(nonQueuedStatus);
            String key = "idem-" + nonQueuedStatus.name();
            when(persistenceService.createQueuedExecution(eq(adminUserId), any(), any(), eq(key)))
                    .thenReturn(existing);
            when(persistenceService.getExecution(orgId, connId, executionId))
                    .thenReturn(existing);

            InfrastructureActionExecutionResponse result = service.triggerExecution(
                    adminUserId, orgId, requestId, key,
                    new InfrastructureActionExecutionRequest(true, "i-0123456789abcdef0", null)
            );
            assertEquals(nonQueuedStatus, result.executionStatus());
            verifyNoInteractions(dispatchService);
        }
    }

    @Test
    void triggerExecutionPropagatesConflictForDifferentIdempotencyKeyWithActiveExecution() {
        setupValidExecutionDependencies();
        when(persistenceService.createQueuedExecution(eq(adminUserId), any(), any(), eq("idem-different-key")))
                .thenThrow(new ResponseStatusException(
                        HttpStatus.CONFLICT,
                        "Action request already has an active, succeeded, or uncertain execution"
                ));

        ResponseStatusException conflict = assertThrows(
                ResponseStatusException.class,
                () -> service.triggerExecution(
                        adminUserId,
                        orgId,
                        requestId,
                        "idem-different-key",
                        new InfrastructureActionExecutionRequest(true, "i-0123456789abcdef0", null)
                )
        );
        assertEquals(HttpStatus.CONFLICT, conflict.getStatusCode());
        verifyNoInteractions(dispatchService);
    }

    private void setupValidExecutionDependencies() {
        org.mockito.Mockito.doReturn(new OrganizationContext(adminUserId, orgId, OrganizationRole.ADMIN))
                .when(authorizationService)
                .requireRole(adminUserId, orgId, OrganizationRole.ADMIN);
        when(authorizationService.requireMembership(approverUserId, orgId))
                .thenReturn(new OrganizationContext(approverUserId, orgId, OrganizationRole.OWNER));

        InfrastructureActionRequest req = approvedRequest(InfrastructureActionType.START_EC2_INSTANCE);
        when(actionRequestRepository.findByIdAndOrganizationIdForUpdate(requestId, orgId))
                .thenReturn(Optional.of(req));

        CloudConnection connection = new CloudConnection();
        connection.setId(connId);
        connection.setOrganizationId(orgId);
        connection.setProvider("AWS");
        connection.setStatus("ACTIVE");
        connection.setAccountId("123456789012");
        connection.setRegion("us-east-1");
        connection.setLastSuccessfulSyncAt(OffsetDateTime.now().minusMinutes(2));
        when(cloudConnectionRepository.findByIdAndOrganizationId(connId, orgId))
                .thenReturn(Optional.of(connection));

        CloudResource resource = new CloudResource();
        resource.setId(resourceId);
        resource.setCloudConnectionId(connId);
        resource.setResourceType("EC2_INSTANCE");
        resource.setExternalResourceId("i-0123456789abcdef0");
        when(cloudResourceRepository.findByIdAndCloudConnectionId(resourceId, connId))
                .thenReturn(Optional.of(resource));
        when(cloudResourceRepository.findAllByCloudConnectionId(connId))
                .thenReturn(List.of(resource));
        when(relationshipRepository.findAllByOrganizationIdAndCloudConnectionId(orgId, connId))
                .thenReturn(List.of());

        when(freshnessRevalidator.revalidate(
                any(), any(), any(), any(), any(), any(), any(), any(), any(), eq(true), eq(true), any()))
                .thenReturn(new ExecutionRevalidationResult(
                        ExecutionRevalidationStatus.ELIGIBLE,
                        true,
                        List.of(),
                        null,
                        OffsetDateTime.now()
                ));
    }

    private InfrastructureActionRequest approvedRequest(InfrastructureActionType actionType) {
        InfrastructureActionRequest req = new InfrastructureActionRequest();
        req.setId(requestId);
        req.setOrganizationId(orgId);
        req.setCloudConnectionId(connId);
        req.setTargetResourceId(resourceId);
        req.setTargetExternalResourceId("i-0123456789abcdef0");
        req.setTargetResourceType("EC2_INSTANCE");
        req.setActionType(actionType);
        req.setRequestedByUserId(requesterUserId);
        req.setPlanStatus(InfrastructureActionStatus.VALIDATED_DRY_RUN);
        req.setLifecycleStatus(InfrastructureActionLifecycleStatus.PLANNED);
        req.setApprovalRequired(true);
        req.setApprovalStatus(InfrastructureActionApprovalStatus.APPROVED);
        req.setMinimumApproverRole(OrganizationRole.ADMIN);
        req.setMinimumExecutorRole(OrganizationRole.ADMIN);
        req.setSelfApprovalProhibited(true);
        req.setDecidedByUserId(approverUserId);
        req.setDecidedAt(OffsetDateTime.now().minusMinutes(1));
        req.setExpiresAt(OffsetDateTime.now().plusHours(1));
        req.setSanitizedParameters(Map.of());
        return req;
    }

    private InfrastructureActionExecutionResponse executionResponse(InfrastructureActionExecutionStatus status) {
        OffsetDateTime now = OffsetDateTime.now();
        return new InfrastructureActionExecutionResponse(
                executionId,
                orgId,
                connId,
                requestId,
                adminUserId,
                "idem-ok",
                InfrastructureActionType.START_EC2_INSTANCE,
                resourceId,
                "i-0123456789abcdef0",
                "EC2_INSTANCE",
                status,
                0,
                null,
                null,
                null,
                Map.of(),
                now,
                null,
                null,
                now,
                now
        );
    }
}
