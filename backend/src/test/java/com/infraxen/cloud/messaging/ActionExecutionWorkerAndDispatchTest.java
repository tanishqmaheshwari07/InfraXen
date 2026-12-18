package com.infraxen.cloud.messaging;

import com.infraxen.cloud.actions.ActionExecutionExecutorRegistry;
import com.infraxen.cloud.actions.InfrastructureActionApprovalPolicy;
import com.infraxen.cloud.actions.InfrastructureActionApprovalStatus;
import com.infraxen.cloud.actions.InfrastructureActionDryRunEngine;
import com.infraxen.cloud.actions.InfrastructureActionExecutionCommand;
import com.infraxen.cloud.actions.InfrastructureActionExecutionLifecyclePolicy;
import com.infraxen.cloud.actions.InfrastructureActionExecutionProperties;
import com.infraxen.cloud.actions.InfrastructureActionExecutionResult;
import com.infraxen.cloud.actions.InfrastructureActionExecutionSnapshot;
import com.infraxen.cloud.actions.InfrastructureActionExecutionStatus;
import com.infraxen.cloud.actions.InfrastructureActionExecutor;
import com.infraxen.cloud.actions.InfrastructureActionFreshnessRevalidator;
import com.infraxen.cloud.actions.InfrastructureActionLifecycleStatus;
import com.infraxen.cloud.actions.InfrastructureActionParameterSanitizer;
import com.infraxen.cloud.actions.InfrastructureActionRegistry;
import com.infraxen.cloud.actions.InfrastructureActionStatus;
import com.infraxen.cloud.actions.InfrastructureActionType;
import com.infraxen.cloud.actions.MockInfrastructureActionExecutor;
import com.infraxen.cloud.actions.MockInfrastructureActionExecutor.MockOutcomeMode;
import com.infraxen.cloud.entity.CloudConnection;
import com.infraxen.cloud.entity.CloudResource;
import com.infraxen.cloud.entity.InfrastructureActionExecution;
import com.infraxen.cloud.entity.InfrastructureActionRequest;
import com.infraxen.cloud.messaging.ActionExecutionWorkerService.ProcessingOutcome;
import com.infraxen.cloud.repository.CloudConnectionRepository;
import com.infraxen.cloud.repository.CloudResourceRelationshipRepository;
import com.infraxen.cloud.repository.CloudResourceRepository;
import com.infraxen.cloud.repository.InfrastructureActionExecutionRepository;
import com.infraxen.cloud.repository.InfrastructureActionRequestRepository;
import com.infraxen.cloud.service.impl.InfrastructureActionExecutionPersistenceServiceImpl;
import com.infraxen.organization.entity.OrganizationRole;
import com.infraxen.organization.security.OrganizationContext;
import com.infraxen.organization.service.OrganizationAuthorizationService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.AmqpConnectException;
import org.springframework.amqp.AmqpRejectAndDontRequeueException;
import org.springframework.amqp.core.MessagePostProcessor;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.ReturnedMessage;
import org.springframework.amqp.rabbit.connection.ConnectionFactory;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.ObjectMapper;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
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
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ActionExecutionWorkerAndDispatchTest {

    private InfrastructureActionExecutionRepository executionRepository;
    private InfrastructureActionRequestRepository actionRequestRepository;
    private CloudConnectionRepository cloudConnectionRepository;
    private CloudResourceRepository cloudResourceRepository;
    private CloudResourceRelationshipRepository relationshipRepository;
    private OrganizationAuthorizationService authorizationService;
    private InfrastructureActionExecutionPersistenceServiceImpl persistenceService;
    private InfrastructureActionExecutionProperties executionProperties;
    private InfrastructureActionFreshnessRevalidator freshnessRevalidator;
    private RabbitTemplate rabbitTemplate;
    private ObjectMapper objectMapper;
    private PlatformTransactionManager txManager;

    private final InfrastructureActionRegistry actionRegistry = new InfrastructureActionRegistry();
    private final InfrastructureActionApprovalPolicy approvalPolicy = new InfrastructureActionApprovalPolicy();
    private final InfrastructureActionParameterSanitizer sanitizer = new InfrastructureActionParameterSanitizer();

    private UUID orgId;
    private UUID connId;
    private UUID reqId;
    private UUID resId;
    private UUID execId;
    private UUID requesterId;
    private UUID actorId;
    private OffsetDateTime now;

    @BeforeEach
    void setUp() {
        executionRepository = mock(InfrastructureActionExecutionRepository.class);
        actionRequestRepository = mock(InfrastructureActionRequestRepository.class);
        cloudConnectionRepository = mock(CloudConnectionRepository.class);
        cloudResourceRepository = mock(CloudResourceRepository.class);
        relationshipRepository = mock(CloudResourceRelationshipRepository.class);
        authorizationService = mock(OrganizationAuthorizationService.class);

        persistenceService = new InfrastructureActionExecutionPersistenceServiceImpl(
                executionRepository,
                actionRequestRepository,
                new InfrastructureActionExecutionLifecyclePolicy(),
                sanitizer
        );
        executionProperties = new InfrastructureActionExecutionProperties();
        executionProperties.setEnabled(true);
        executionProperties.setAllowedActionTypes(Set.of(InfrastructureActionType.START_EC2_INSTANCE));
        freshnessRevalidator = new InfrastructureActionFreshnessRevalidator(
                actionRegistry,
                approvalPolicy,
                new InfrastructureActionDryRunEngine(approvalPolicy),
                executionProperties
        );
        rabbitTemplate = mock(RabbitTemplate.class);
        objectMapper = new ObjectMapper();
        txManager = mock(PlatformTransactionManager.class);
        when(txManager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());

        orgId = UUID.randomUUID();
        connId = UUID.randomUUID();
        reqId = UUID.randomUUID();
        resId = UUID.randomUUID();
        execId = UUID.randomUUID();
        requesterId = UUID.randomUUID();
        actorId = UUID.randomUUID();
        now = OffsetDateTime.now();
    }

    @Test
    void rabbitConfig_declaresDurableExecutionQueueAndDlqAndMinimalMessage() {
        ActionExecutionRabbitConfig config = new ActionExecutionRabbitConfig();
        Queue queue = config.actionExecutionQueue();
        Queue dlq = config.actionExecutionDeadLetterQueue();

        assertTrue(queue.isDurable());
        assertTrue(dlq.isDurable());
        assertEquals(ActionExecutionRabbitConfig.EXECUTION_DLX,
                queue.getArguments().get("x-dead-letter-exchange"));
        assertEquals(ActionExecutionRabbitConfig.EXECUTION_DLQ_ROUTING_KEY,
                queue.getArguments().get("x-dead-letter-routing-key"));

        var factory = config.actionExecutionListenerFactory(
                mock(ConnectionFactory.class),
                config.actionExecutionRejectRecoverer());
        assertNotNull(factory);
        assertNotNull(factory.getAdviceChain());
        assertTrue(factory.getAdviceChain().length > 0);

        ActionExecutionJobMessage msg = ActionExecutionJobMessage.of(execId, orgId, connId);
        assertEquals(1, msg.schemaVersion());
        assertEquals(execId, msg.executionId());
        assertEquals(orgId, msg.organizationId());
        assertEquals(connId, msg.cloudConnectionId());
    }

    @Test
    void dispatchService_handlesTransientFailuresBoundedRetriesAndTerminalRecovery() {
        InfrastructureActionExecution execution = queuedExecutionWithValidSnapshot();
        when(executionRepository.findByIdAndOrganizationIdAndCloudConnectionIdForUpdate(execId, orgId, connId))
                .thenReturn(Optional.of(execution));
        when(executionRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        ActionExecutionDispatchService dispatchService =
                new ActionExecutionDispatchService(executionRepository, rabbitTemplate, objectMapper);

        // 1. Transient RabbitMQ failure marks FAILED with backoff, not permanently stranded
        doThrow(new AmqpConnectException(new RuntimeException("broker down")))
                .when(rabbitTemplate).convertAndSend(
                        any(String.class),
                        any(String.class),
                        any(String.class),
                        any(MessagePostProcessor.class),
                        any(CorrelationData.class));

        assertFalse(dispatchService.dispatchPendingExecution(orgId, connId, execId));
        assertEquals("FAILED", execution.getDispatchStatus());
        assertEquals(1, execution.getDispatchAttemptCount());
        assertNotNull(execution.getNextDispatchAttemptAt());

        // Tight retry before backoff expires is skipped
        assertFalse(dispatchService.dispatchPendingExecution(orgId, connId, execId));

        // 2. Once backoff expires and broker ACKs confirmation, outbox batch recovers and publishes
        execution.setNextDispatchAttemptAt(now.minusSeconds(5));
        when(executionRepository.findRecoverableOutboxExecutions(
                eq(InfrastructureActionExecutionStatus.QUEUED), eq(List.of("PENDING", "FAILED")), any(), any()))
                .thenReturn(List.of(execution));
        org.mockito.Mockito.doAnswer(inv -> {
            CorrelationData cd = inv.getArgument(4);
            cd.getFuture().complete(new CorrelationData.Confirm(true, null));
            return null;
        }).when(rabbitTemplate).convertAndSend(
                any(String.class),
                any(String.class),
                any(String.class),
                any(MessagePostProcessor.class),
                any(CorrelationData.class));

        assertEquals(1, dispatchService.dispatchPendingOutboxBatch(10));
        assertEquals("PUBLISHED", execution.getDispatchStatus());
        assertNull(execution.getNextDispatchAttemptAt());

        // Duplicate dispatch call does not re-publish
        assertFalse(dispatchService.dispatchPendingExecution(orgId, connId, execId));
        verify(rabbitTemplate, times(2)).convertAndSend(
                eq(ActionExecutionRabbitConfig.EXECUTION_EXCHANGE),
                eq(ActionExecutionRabbitConfig.EXECUTION_ROUTING_KEY),
                any(String.class),
                any(MessagePostProcessor.class),
                any(CorrelationData.class)
        );

        // 3. Exhausting retries marks TERMINAL_FAILED and resetTerminalDispatchForRecovery restores PENDING
        execution.setDispatchStatus("FAILED");
        execution.setDispatchAttemptCount(ActionExecutionDispatchService.MAX_DISPATCH_ATTEMPTS - 1);
        execution.setNextDispatchAttemptAt(null);
        doThrow(new AmqpConnectException(new RuntimeException("broker down")))
                .when(rabbitTemplate).convertAndSend(
                        any(String.class),
                        any(String.class),
                        any(String.class),
                        any(MessagePostProcessor.class),
                        any(CorrelationData.class));

        assertFalse(dispatchService.dispatchPendingExecution(orgId, connId, execId));
        assertEquals("TERMINAL_FAILED", execution.getDispatchStatus());
        assertEquals(ActionExecutionDispatchService.MAX_DISPATCH_ATTEMPTS, execution.getDispatchAttemptCount());

        dispatchService.resetTerminalDispatchForRecovery(orgId, connId, execId);
        assertEquals("PENDING", execution.getDispatchStatus());
        assertEquals(0, execution.getDispatchAttemptCount());
    }

    @Test
    void dispatchService_failsConservativelyOnBrokerNackReturnedMessageAndTimeoutWithoutMarkingPublished() {
        InfrastructureActionExecution execution = queuedExecutionWithValidSnapshot();
        when(executionRepository.findByIdAndOrganizationIdAndCloudConnectionIdForUpdate(execId, orgId, connId))
                .thenReturn(Optional.of(execution));
        when(executionRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        ActionExecutionDispatchService dispatchService = new ActionExecutionDispatchService(
                executionRepository, rabbitTemplate, objectMapper, null, null, Duration.ofMillis(50));

        // 1. Broker NACK -> FAILED + sanitized error code, never PUBLISHED
        org.mockito.Mockito.doAnswer(inv -> {
            CorrelationData cd = inv.getArgument(4);
            cd.getFuture().complete(new CorrelationData.Confirm(false, "nack secret=doNotLeak"));
            return null;
        }).when(rabbitTemplate).convertAndSend(
                any(String.class), any(String.class), any(String.class),
                any(MessagePostProcessor.class), any(CorrelationData.class));

        assertFalse(dispatchService.dispatchPendingExecution(orgId, connId, execId));
        assertEquals("FAILED", execution.getDispatchStatus());
        assertEquals("BROKER_NACK", execution.getLastDispatchError());
        assertNull(execution.getDispatchedAt());

        // 2. Returned unroutable message even with ACK=true -> MESSAGE_RETURNED_UNROUTABLE, never PUBLISHED
        execution.setNextDispatchAttemptAt(now.minusSeconds(5));
        org.mockito.Mockito.doAnswer(inv -> {
            CorrelationData cd = inv.getArgument(4);
            cd.setReturned(new ReturnedMessage(
                    new org.springframework.amqp.core.Message(new byte[0]),
                    312,
                    "NO_ROUTE",
                    ActionExecutionRabbitConfig.EXECUTION_EXCHANGE,
                    "bad.key"));
            cd.getFuture().complete(new CorrelationData.Confirm(true, null));
            return null;
        }).when(rabbitTemplate).convertAndSend(
                any(String.class), any(String.class), any(String.class),
                any(MessagePostProcessor.class), any(CorrelationData.class));

        assertFalse(dispatchService.dispatchPendingExecution(orgId, connId, execId));
        assertEquals("FAILED", execution.getDispatchStatus());
        assertEquals("MESSAGE_RETURNED_UNROUTABLE", execution.getLastDispatchError());
        assertNull(execution.getDispatchedAt());

        // 3. Confirmation timeout (ambiguous unconfirmed publish) -> CONFIRMATION_TIMEOUT, remains recoverable
        execution.setNextDispatchAttemptAt(now.minusSeconds(5));
        org.mockito.Mockito.doAnswer(inv -> null).when(rabbitTemplate).convertAndSend(
                any(String.class), any(String.class), any(String.class),
                any(MessagePostProcessor.class), any(CorrelationData.class));

        assertFalse(dispatchService.dispatchPendingExecution(orgId, connId, execId));
        assertEquals("FAILED", execution.getDispatchStatus());
        assertEquals("CONFIRMATION_TIMEOUT", execution.getLastDispatchError());
        assertEquals(3, execution.getDispatchAttemptCount());
        assertNull(execution.getDispatchedAt());
    }

    @Test
    void worker_rejectsMalformedMessagesAndDuplicatesNeverReinvokeExecutor() {
        AtomicInteger invocations = new AtomicInteger();
        InfrastructureActionExecutor mockExecutor = countingSuccessMock(invocations);
        ActionExecutionWorkerService workerService = buildWorkerService(List.of(mockExecutor), txManager);

        InfrastructureActionExecution execution = queuedExecutionWithValidSnapshot();
        wireEligibleDependencies(execution);

        ActionExecutionJobMessage msg = ActionExecutionJobMessage.of(execId, orgId, connId);
        assertEquals(ProcessingOutcome.EXECUTED, workerService.processExecutionMessage(msg, "worker-a"));
        assertEquals(InfrastructureActionExecutionStatus.SUCCEEDED, execution.getExecutionStatus());
        assertEquals(true, execution.getResultMetadata().get("mockExecutor"));
        assertEquals(true, execution.getResultMetadata().get("simulated"));
        assertEquals(false, execution.getResultMetadata().get("realAwsExecuted"));
        assertNotNull(execution.getExecutorDispatchedAt());

        // Duplicate delivery on SUCCEEDED or UNKNOWN ignores without calling executor
        assertEquals(ProcessingOutcome.DUPLICATE_IGNORED, workerService.processExecutionMessage(msg, "worker-b"));
        execution.setExecutionStatus(InfrastructureActionExecutionStatus.UNKNOWN);
        assertEquals(ProcessingOutcome.DUPLICATE_IGNORED, workerService.processExecutionMessage(msg, "worker-c"));
        assertEquals(1, invocations.get());

        // Malformed message -> AmqpRejectAndDontRequeueException
        ActionExecutionWorker listener = new ActionExecutionWorker(workerService, objectMapper);
        assertThrows(AmqpRejectAndDontRequeueException.class, () -> listener.processExecutionJob(""));
        assertThrows(AmqpRejectAndDontRequeueException.class, () -> listener.processExecutionJob("{bad json"));
    }

    @Test
    void worker_blocksRevokedRoleExpiredStaleInventoryAndTamperedSnapshotWithoutInvokingExecutor() {
        AtomicInteger invocations = new AtomicInteger();
        InfrastructureActionExecutor mockExecutor = countingSuccessMock(invocations);
        ActionExecutionWorkerService workerService = buildWorkerService(List.of(mockExecutor), txManager);
        ActionExecutionJobMessage msg = ActionExecutionJobMessage.of(execId, orgId, connId);

        // 1. Revoked actor membership -> FAILED, executor not called
        InfrastructureActionExecution exec1 = queuedExecutionWithValidSnapshot();
        wireEligibleDependencies(exec1);
        doThrow(new ResponseStatusException(HttpStatus.FORBIDDEN, "Not a member"))
                .when(authorizationService).requireMembership(actorId, orgId);
        assertEquals(ProcessingOutcome.REJECTED_POLICY_OR_DISABLED, workerService.processExecutionMessage(msg, "w"));
        assertEquals(InfrastructureActionExecutionStatus.FAILED, exec1.getExecutionStatus());

        // 2. Demoted actor (MEMBER instead of ADMIN) -> FAILED
        InfrastructureActionExecution exec2 = queuedExecutionWithValidSnapshot();
        wireEligibleDependencies(exec2);
        doReturn(new OrganizationContext(orgId, actorId, OrganizationRole.MEMBER))
                .when(authorizationService).requireMembership(actorId, orgId);
        assertEquals(ProcessingOutcome.REJECTED_POLICY_OR_DISABLED, workerService.processExecutionMessage(msg, "w"));
        assertEquals(InfrastructureActionExecutionStatus.FAILED, exec2.getExecutionStatus());

        // 3. Stale inventory (>24h) -> FAILED
        InfrastructureActionExecution exec3 = queuedExecutionWithValidSnapshot();
        CloudConnection staleConn = activeAwsConnection();
        staleConn.setLastSuccessfulSyncAt(now.minusHours(25));
        wireEligibleDependencies(exec3, approvedRequest(), staleConn, stoppedEc2());
        assertEquals(ProcessingOutcome.REJECTED_POLICY_OR_DISABLED, workerService.processExecutionMessage(msg, "w"));
        assertEquals("INELIGIBLE_INVENTORY", exec3.getFailureCode());

        // 4. Connection region mismatch -> FAILED
        InfrastructureActionExecution exec4 = queuedExecutionWithValidSnapshot();
        CloudConnection wrongRegion = activeAwsConnection();
        wrongRegion.setRegion("us-east-1");
        wireEligibleDependencies(exec4, approvedRequest(), wrongRegion, stoppedEc2());
        assertEquals(ProcessingOutcome.REJECTED_POLICY_OR_DISABLED, workerService.processExecutionMessage(msg, "w"));
        assertEquals("CONNECTION_CONTEXT_MISMATCH", exec4.getFailureCode());

        // 5. Tampered snapshot digest -> FAILED
        InfrastructureActionExecution exec5 = queuedExecutionWithValidSnapshot();
        exec5.setSnapshotDigest("b".repeat(64));
        wireEligibleDependencies(exec5);
        assertEquals(ProcessingOutcome.REJECTED_POLICY_OR_DISABLED, workerService.processExecutionMessage(msg, "w"));
        assertEquals("INELIGIBLE_SNAPSHOT", exec5.getFailureCode());

        // 6. Cancelled / expired request -> FAILED
        InfrastructureActionExecution exec6 = queuedExecutionWithValidSnapshot();
        InfrastructureActionRequest expiredReq = approvedRequest();
        expiredReq.setExpiresAt(now.minusMinutes(1));
        wireEligibleDependencies(exec6, expiredReq, activeAwsConnection(), stoppedEc2());
        assertEquals(ProcessingOutcome.REJECTED_POLICY_OR_DISABLED, workerService.processExecutionMessage(msg, "w"));
        assertEquals("INELIGIBLE_LIFECYCLE", exec6.getFailureCode());

        assertEquals(0, invocations.get());
    }

    @Test
    void concurrentWorkerClaims_onlyOneWorkerExecutes() throws Exception {
        InfrastructureActionExecution shared = queuedExecutionWithValidSnapshot();
        wireEligibleDependencies(shared);
        ReentrantLock lock = new ReentrantLock();
        AtomicInteger invocations = new AtomicInteger();

        PlatformTransactionManager lockingTxManager = new PlatformTransactionManager() {
            @Override
            public TransactionStatus getTransaction(org.springframework.transaction.TransactionDefinition def) {
                lock.lock();
                return new SimpleTransactionStatus();
            }

            @Override
            public void commit(TransactionStatus status) {
                if (lock.isHeldByCurrentThread()) lock.unlock();
            }

            @Override
            public void rollback(TransactionStatus status) {
                if (lock.isHeldByCurrentThread()) lock.unlock();
            }
        };

        ActionExecutionWorkerService workerService = buildWorkerService(
                List.of(countingSuccessMock(invocations)), lockingTxManager);

        ActionExecutionJobMessage msg = ActionExecutionJobMessage.of(execId, orgId, connId);
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch go = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<ProcessingOutcome> f1 = pool.submit(() -> {
                ready.countDown();
                go.await();
                return workerService.processExecutionMessage(msg, "w-1");
            });
            Future<ProcessingOutcome> f2 = pool.submit(() -> {
                ready.countDown();
                go.await();
                return workerService.processExecutionMessage(msg, "w-2");
            });
            ready.await();
            go.countDown();
            List<ProcessingOutcome> outcomes = List.of(f1.get(), f2.get());
            assertTrue(outcomes.contains(ProcessingOutcome.EXECUTED));
            assertTrue(outcomes.contains(ProcessingOutcome.DUPLICATE_IGNORED));
            assertEquals(1, invocations.get());
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void leaseRecoveryAndExecutorException_failClosedAndDistinguishPreVsPostDispatch() {
        InfrastructureActionExecution preDispatch = queuedExecutionWithValidSnapshot();
        preDispatch.setExecutionStatus(InfrastructureActionExecutionStatus.RUNNING);
        preDispatch.setLeaseExpiresAt(now.minusMinutes(1));
        preDispatch.setExecutorDispatchedAt(null);

        InfrastructureActionExecution postDispatch = queuedExecutionWithValidSnapshot();
        UUID postId = UUID.randomUUID();
        postDispatch.setId(postId);
        postDispatch.setExecutionStatus(InfrastructureActionExecutionStatus.RUNNING);
        postDispatch.setLeaseExpiresAt(now.minusMinutes(1));
        postDispatch.setExecutorDispatchedAt(now.minusMinutes(2));

        InfrastructureActionExecution active = queuedExecutionWithValidSnapshot();
        UUID activeId = UUID.randomUUID();
        active.setId(activeId);
        active.setExecutionStatus(InfrastructureActionExecutionStatus.RUNNING);
        active.setLeaseExpiresAt(now.plusMinutes(4));

        when(executionRepository.findByExecutionStatusAndLeaseExpiresAtLessThanEqualOrderByLeaseExpiresAtAscIdAsc(
                eq(InfrastructureActionExecutionStatus.RUNNING), any(), any()))
                .thenReturn(List.of(preDispatch, postDispatch, active));
        when(executionRepository.findByIdAndOrganizationIdAndCloudConnectionIdForUpdate(execId, orgId, connId))
                .thenReturn(Optional.of(preDispatch));
        when(executionRepository.findByIdAndOrganizationIdAndCloudConnectionIdForUpdate(postId, orgId, connId))
                .thenReturn(Optional.of(postDispatch));
        when(executionRepository.findByIdAndOrganizationIdAndCloudConnectionIdForUpdate(activeId, orgId, connId))
                .thenReturn(Optional.of(active));
        when(executionRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        ActionExecutionWorkerService workerService = buildWorkerService(List.of(), txManager);
        int recovered = workerService.recoverExpiredLeases(now);
        assertEquals(2, recovered);
        assertEquals(InfrastructureActionExecutionStatus.FAILED, preDispatch.getExecutionStatus());
        assertEquals(InfrastructureActionExecutionStatus.UNKNOWN, postDispatch.getExecutionStatus());
        assertEquals(InfrastructureActionExecutionStatus.RUNNING, active.getExecutionStatus());
    }

    private ActionExecutionWorkerService buildWorkerService(
            List<InfrastructureActionExecutor> executors,
            PlatformTransactionManager transactionManager) {
        return new ActionExecutionWorkerService(
                executionRepository,
                actionRequestRepository,
                cloudConnectionRepository,
                cloudResourceRepository,
                relationshipRepository,
                authorizationService,
                persistenceService,
                actionRegistry,
                new ActionExecutionExecutorRegistry(executors),
                executionProperties,
                freshnessRevalidator,
                transactionManager
        );
    }

    private InfrastructureActionExecutor countingSuccessMock(AtomicInteger invocations) {
        var delegate = new MockInfrastructureActionExecutor(
                InfrastructureActionType.START_EC2_INSTANCE, MockOutcomeMode.SIMULATED_SUCCESS);
        return new InfrastructureActionExecutor() {
            @Override
            public InfrastructureActionType supportedActionType() {
                return delegate.supportedActionType();
            }

            @Override
            public InfrastructureActionExecutionResult execute(InfrastructureActionExecutionCommand command) {
                invocations.incrementAndGet();
                return delegate.execute(command);
            }
        };
    }

    private void wireEligibleDependencies(InfrastructureActionExecution execution) {
        wireEligibleDependencies(execution, approvedRequest(), activeAwsConnection(), stoppedEc2());
    }

    private void wireEligibleDependencies(
            InfrastructureActionExecution execution,
            InfrastructureActionRequest request,
            CloudConnection connection,
            CloudResource targetResource) {
        when(executionRepository.findActionRequestIdByIdAndOrganizationIdAndCloudConnectionId(execId, orgId, connId))
                .thenReturn(Optional.of(reqId));
        when(executionRepository.findByIdAndOrganizationIdAndCloudConnectionId(execId, orgId, connId))
                .thenReturn(Optional.of(execution));
        when(executionRepository.findByIdAndOrganizationIdAndCloudConnectionIdForUpdate(execId, orgId, connId))
                .thenReturn(Optional.of(execution));
        when(actionRequestRepository.findByIdAndOrganizationIdAndCloudConnectionIdForUpdate(reqId, orgId, connId))
                .thenReturn(Optional.of(request));
        doReturn(new OrganizationContext(orgId, actorId, OrganizationRole.ADMIN))
                .when(authorizationService).requireMembership(actorId, orgId);
        when(cloudConnectionRepository.findByIdAndOrganizationId(connId, orgId))
                .thenReturn(Optional.of(connection));
        when(cloudResourceRepository.findByIdAndCloudConnectionId(resId, connId))
                .thenReturn(Optional.of(targetResource));
        when(cloudResourceRepository.findAllByCloudConnectionId(connId))
                .thenReturn(List.of(targetResource));
        when(relationshipRepository.findAllByOrganizationIdAndCloudConnectionId(orgId, connId))
                .thenReturn(List.of());
        when(executionRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
    }

    private InfrastructureActionExecution queuedExecutionWithValidSnapshot() {
        InfrastructureActionRequest req = approvedRequest();
        CloudConnection conn = activeAwsConnection();
        InfrastructureActionExecutionSnapshot snap = InfrastructureActionExecutionSnapshot.fromPersistedRequest(
                req,
                actionRegistry.getDescriptor(InfrastructureActionType.START_EC2_INSTANCE),
                sanitizer,
                conn,
                now
        );
        InfrastructureActionExecution e = new InfrastructureActionExecution();
        e.setId(execId);
        e.setOrganizationId(orgId);
        e.setCloudConnectionId(connId);
        e.setActionRequestId(reqId);
        e.setTriggeredByUserId(actorId);
        e.setIdempotencyKey("idem-worker");
        e.setExecutionStatus(InfrastructureActionExecutionStatus.QUEUED);
        e.setActionType(InfrastructureActionType.START_EC2_INSTANCE);
        e.setTargetResourceId(resId);
        e.setTargetExternalResourceId("i-0123");
        e.setTargetResourceType("EC2_INSTANCE");
        e.setAwsAccountId("123456789012");
        e.setAwsRegion("ap-south-1");
        e.setSnapshotVersion(snap.snapshotVersion());
        e.setSnapshotDigest(snap.canonicalDigest());
        e.setApprovedParametersSnapshot(snap.approvedParameters());
        e.setDispatchStatus("PENDING");
        e.setCreatedAt(now);
        return e;
    }

    private InfrastructureActionRequest approvedRequest() {
        InfrastructureActionRequest r = new InfrastructureActionRequest();
        r.setId(reqId);
        r.setOrganizationId(orgId);
        r.setCloudConnectionId(connId);
        r.setTargetResourceId(resId);
        r.setTargetExternalResourceId("i-0123");
        r.setTargetResourceType("EC2_INSTANCE");
        r.setActionType(InfrastructureActionType.START_EC2_INSTANCE);
        r.setRequestedByUserId(requesterId);
        r.setPlanStatus(InfrastructureActionStatus.VALIDATED_DRY_RUN);
        r.setLifecycleStatus(InfrastructureActionLifecycleStatus.PLANNED);
        r.setApprovalRequired(true);
        r.setApprovalStatus(InfrastructureActionApprovalStatus.APPROVED);
        r.setMinimumApproverRole(OrganizationRole.ADMIN);
        r.setMinimumExecutorRole(OrganizationRole.ADMIN);
        r.setDecidedByUserId(actorId);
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
        conn.setLastSuccessfulSyncAt(now.minusMinutes(10));
        return conn;
    }

    private CloudResource stoppedEc2() {
        CloudResource res = new CloudResource();
        res.setId(resId);
        res.setCloudConnectionId(connId);
        res.setResourceType("EC2_INSTANCE");
        res.setExternalResourceId("i-0123");
        res.setResourceName("web-01");
        res.setLifecycleStatus("ACTIVE");
        res.setDetails(Map.of("state", "stopped"));
        return res;
    }

    @Test
    void authorizeExecutorDispatch_enforcesAllPreconditionsAndDeniesDbFailuresWithoutInvokingExecutor() {
        OffsetDateTime checkNow = OffsetDateTime.now();
        InfrastructureActionExecution running = queuedExecutionWithValidSnapshot();
        running.setExecutionStatus(InfrastructureActionExecutionStatus.RUNNING);
        running.setWorkerId("worker-1");
        running.setLeaseExpiresAt(checkNow.plusMinutes(5));
        running.setExecutorDispatchedAt(null);

        InfrastructureActionRequest req = approvedRequest();
        CloudConnection conn = activeAwsConnection();

        PlatformTransactionManager txManager = mock(PlatformTransactionManager.class);
        when(txManager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        ActionExecutionWorkerService worker = buildWorkerService(
                List.of(new MockInfrastructureActionExecutor(
                        InfrastructureActionType.START_EC2_INSTANCE,
                        MockOutcomeMode.SIMULATED_SUCCESS)),
                txManager);

        // Wire canonical Request -> Execution + Connection lookups
        when(executionRepository.findActionRequestIdByIdAndOrganizationIdAndCloudConnectionId(execId, orgId, connId))
                .thenReturn(Optional.of(reqId));
        when(actionRequestRepository.findByIdAndOrganizationIdAndCloudConnectionIdForUpdate(reqId, orgId, connId))
                .thenReturn(Optional.of(req));
        when(cloudConnectionRepository.findByIdAndOrganizationId(connId, orgId))
                .thenReturn(Optional.of(conn));
        when(executionRepository.findByIdAndOrganizationIdAndCloudConnectionIdForUpdate(execId, orgId, connId))
                .thenReturn(Optional.of(running));
        when(executionRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(executionRepository.saveAndFlush(any())).thenAnswer(inv -> inv.getArgument(0));

        // 1. Valid RUNNING, valid lease, matching worker, PLANNED request, ACTIVE conn, flag+allowlist -> authorized
        var allowed = worker.authorizeExecutorDispatch(orgId, connId, execId, "worker-1", checkNow);
        assertTrue(allowed.authorized());
        assertNotNull(running.getExecutorDispatchedAt());

        // 2. Dispatch marker already present -> denied
        var alreadyDispatched = worker.authorizeExecutorDispatch(orgId, connId, execId, "worker-1", checkNow);
        assertFalse(alreadyDispatched.authorized());
        assertEquals("ALREADY_DISPATCHED", alreadyDispatched.reasonCode());

        // 3. Terminal / non-RUNNING statuses -> denied
        running.setExecutorDispatchedAt(null);
        for (InfrastructureActionExecutionStatus status : List.of(
                InfrastructureActionExecutionStatus.FAILED,
                InfrastructureActionExecutionStatus.UNKNOWN,
                InfrastructureActionExecutionStatus.SUCCEEDED,
                InfrastructureActionExecutionStatus.CANCELLED)) {
            running.setExecutionStatus(status);
            var denied = worker.authorizeExecutorDispatch(orgId, connId, execId, "worker-1", checkNow);
            assertFalse(denied.authorized());
            assertEquals("INVALID_STATUS_" + status, denied.reasonCode());
        }

        // 4. Worker ID mismatch -> denied (without settling owned RUNNING execution)
        running.setExecutionStatus(InfrastructureActionExecutionStatus.RUNNING);
        running.setLeaseExpiresAt(checkNow.plusMinutes(5));
        var wrongWorker = worker.authorizeExecutorDispatch(orgId, connId, execId, "worker-2", checkNow);
        assertFalse(wrongWorker.authorized());
        assertEquals("WORKER_MISMATCH", wrongWorker.reasonCode());
        assertEquals(InfrastructureActionExecutionStatus.RUNNING, running.getExecutionStatus());

        // 5. Expired lease -> denied and settles RUNNING -> FAILED (pre-dispatch)
        running.setLeaseExpiresAt(checkNow.minusSeconds(1));
        var expired = worker.authorizeExecutorDispatch(orgId, connId, execId, "worker-1", checkNow);
        assertFalse(expired.authorized());
        assertEquals("LEASE_EXPIRED", expired.reasonCode());
        assertEquals(InfrastructureActionExecutionStatus.FAILED, running.getExecutionStatus());

        // 6. Request cancelled between claim and dispatch auth -> denied and settles RUNNING -> FAILED
        running.setExecutionStatus(InfrastructureActionExecutionStatus.RUNNING);
        running.setWorkerId("worker-1");
        running.setLeaseExpiresAt(checkNow.plusMinutes(5));
        req.setLifecycleStatus(InfrastructureActionLifecycleStatus.CANCELLED);
        var cancelledReq = worker.authorizeExecutorDispatch(orgId, connId, execId, "worker-1", checkNow);
        assertFalse(cancelledReq.authorized());
        assertEquals("REQUEST_INVALID_OR_EXPIRED", cancelledReq.reasonCode());
        assertEquals(InfrastructureActionExecutionStatus.FAILED, running.getExecutionStatus());

        // 7. Missing / tenant mismatch -> denied
        req.setLifecycleStatus(InfrastructureActionLifecycleStatus.PLANNED);
        when(executionRepository.findByIdAndOrganizationIdAndCloudConnectionIdForUpdate(execId, orgId, connId))
                .thenReturn(Optional.empty());
        var missing = worker.authorizeExecutorDispatch(orgId, connId, execId, "worker-1", checkNow);
        assertFalse(missing.authorized());
        assertEquals("EXECUTION_NOT_FOUND", missing.reasonCode());

        // 8. Action not allowlisted -> denied and settles RUNNING -> FAILED
        running.setExecutionStatus(InfrastructureActionExecutionStatus.RUNNING);
        running.setWorkerId("worker-1");
        running.setLeaseExpiresAt(checkNow.plusMinutes(5));
        when(executionRepository.findByIdAndOrganizationIdAndCloudConnectionIdForUpdate(execId, orgId, connId))
                .thenReturn(Optional.of(running));
        executionProperties.setAllowedActionTypes(Set.of());
        var notAllowlisted = worker.authorizeExecutorDispatch(orgId, connId, execId, "worker-1", checkNow);
        assertFalse(notAllowlisted.authorized());
        assertEquals("ACTION_NOT_ALLOWLISTED", notAllowlisted.reasonCode());
        assertEquals(InfrastructureActionExecutionStatus.FAILED, running.getExecutionStatus());

        // 9. Feature flag disabled -> denied and settles RUNNING -> FAILED
        running.setExecutionStatus(InfrastructureActionExecutionStatus.RUNNING);
        running.setWorkerId("worker-1");
        running.setLeaseExpiresAt(checkNow.plusMinutes(5));
        executionProperties.setEnabled(false);
        var disabled = worker.authorizeExecutorDispatch(orgId, connId, execId, "worker-1", checkNow);
        assertFalse(disabled.authorized());
        assertEquals("EXECUTION_DISABLED", disabled.reasonCode());
        assertEquals(InfrastructureActionExecutionStatus.FAILED, running.getExecutionStatus());
    }

    @Test
    void processJob_whenLeaseExpiresAndRecoveryMarksFailedBeforeDispatchAuth_neverInvokesExecutor() {
        InfrastructureActionExecution exec = queuedExecutionWithValidSnapshot();
        wireEligibleDependencies(exec);

        when(executionRepository.saveAndFlush(any())).thenAnswer(inv -> inv.getArgument(0));
        InfrastructureActionExecutor spyExecutor = mock(InfrastructureActionExecutor.class);
        when(spyExecutor.supportedActionType()).thenReturn(InfrastructureActionType.START_EC2_INSTANCE);

        PlatformTransactionManager txManager = mock(PlatformTransactionManager.class);
        when(txManager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        ActionExecutionWorkerService worker = buildWorkerService(List.of(spyExecutor), txManager);

        // Force dispatch-auth lock lookup (after claimQueuedExecution sets RUNNING) to see FAILED
        when(executionRepository.findByIdAndOrganizationIdAndCloudConnectionIdForUpdate(execId, orgId, connId))
                .thenAnswer(inv -> {
                    if (exec.getExecutionStatus() == InfrastructureActionExecutionStatus.RUNNING) {
                        exec.setExecutionStatus(InfrastructureActionExecutionStatus.FAILED);
                    }
                    return Optional.of(exec);
                });

        ProcessingOutcome outcome = worker.processExecutionMessage(
                new ActionExecutionJobMessage(1, execId, orgId, connId),
                "worker-race");

        assertEquals(ProcessingOutcome.DUPLICATE_IGNORED, outcome);
        verify(spyExecutor, org.mockito.Mockito.never()).execute(any());
    }

    @Test
    void processJob_whenDispatchAuthThrowsDbException_neverInvokesExecutor() {
        InfrastructureActionExecution exec = queuedExecutionWithValidSnapshot();
        wireEligibleDependencies(exec);
        when(executionRepository.saveAndFlush(any())).thenThrow(new IllegalStateException("DB commit failed"));

        InfrastructureActionExecutor spyExecutor = mock(InfrastructureActionExecutor.class);
        when(spyExecutor.supportedActionType()).thenReturn(InfrastructureActionType.START_EC2_INSTANCE);

        PlatformTransactionManager txManager = mock(PlatformTransactionManager.class);
        when(txManager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        ActionExecutionWorkerService worker = buildWorkerService(List.of(spyExecutor), txManager);

        ProcessingOutcome outcome = worker.processExecutionMessage(
                new ActionExecutionJobMessage(1, execId, orgId, connId),
                "worker-db-fail");

        assertEquals(ProcessingOutcome.REJECTED_POLICY_OR_DISABLED, outcome);
        verify(spyExecutor, org.mockito.Mockito.never()).execute(any());
    }

    @Test
    void processExecutionMessage_whenReaperMarksUnknownWhileExecutorRuns_preservesUnknownWithoutOverwriting() {
        InfrastructureActionExecution exec = queuedExecutionWithValidSnapshot();
        wireEligibleDependencies(exec);
        when(executionRepository.saveAndFlush(any())).thenAnswer(inv -> inv.getArgument(0));

        InfrastructureActionExecutor slowExecutor = new InfrastructureActionExecutor() {
            @Override
            public InfrastructureActionType supportedActionType() {
                return InfrastructureActionType.START_EC2_INSTANCE;
            }

            @Override
            public InfrastructureActionExecutionResult execute(InfrastructureActionExecutionCommand command) {
                // Simulate lease reaper transitioning RUNNING -> UNKNOWN while executor was running
                exec.setExecutionStatus(InfrastructureActionExecutionStatus.UNKNOWN);
                return new InfrastructureActionExecutionResult(
                        InfrastructureActionExecutionStatus.SUCCEEDED,
                        "CONFIRMED_LATE",
                        null,
                        null,
                        Map.of()
                );
            }
        };

        PlatformTransactionManager txManager = mock(PlatformTransactionManager.class);
        when(txManager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        ActionExecutionWorkerService worker = buildWorkerService(List.of(slowExecutor), txManager);

        ProcessingOutcome outcome = worker.processExecutionMessage(
                ActionExecutionJobMessage.of(execId, orgId, connId),
                "worker-slow");

        assertEquals(ProcessingOutcome.DUPLICATE_IGNORED, outcome);
        assertEquals(InfrastructureActionExecutionStatus.UNKNOWN, exec.getExecutionStatus());
    }

    @Test
    void dispatchService_incrementsAttemptCountOnFirstSuccessAndRetrySuccessWithoutDoubleIncrement() throws Exception {
        ActionExecutionDispatchService dispatchService =
                new ActionExecutionDispatchService(executionRepository, rabbitTemplate, objectMapper);
        InfrastructureActionExecution execution = queuedExecutionWithValidSnapshot();
        when(executionRepository.findByIdAndOrganizationIdAndCloudConnectionIdForUpdate(execId, orgId, connId))
                .thenReturn(Optional.of(execution));
        when(executionRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(rabbitTemplate.isConfirmListener()).thenReturn(true);
        when(rabbitTemplate.isReturnListener()).thenReturn(true);

        doAnswer(inv -> {
            CorrelationData cd = inv.getArgument(4);
            cd.getFuture().complete(new CorrelationData.Confirm(true, null));
            return null;
        }).when(rabbitTemplate).convertAndSend(
                any(String.class), any(String.class), any(String.class),
                any(MessagePostProcessor.class), any(CorrelationData.class));

        // 1. First-attempt success -> dispatchAttemptCount becomes 1 (no double increment)
        assertTrue(dispatchService.dispatchPendingExecution(orgId, connId, execId));
        assertEquals("PUBLISHED", execution.getDispatchStatus());
        assertEquals(1, execution.getDispatchAttemptCount());

        // 2. Retry success after 1 failure -> dispatchAttemptCount becomes 2
        InfrastructureActionExecution retried = queuedExecutionWithValidSnapshot();
        retried.setId(UUID.randomUUID());
        retried.setDispatchStatus("FAILED");
        retried.setDispatchAttemptCount(1);
        retried.setNextDispatchAttemptAt(null);
        when(executionRepository.findByIdAndOrganizationIdAndCloudConnectionIdForUpdate(retried.getId(), orgId, connId))
                .thenReturn(Optional.of(retried));

        assertTrue(dispatchService.dispatchPendingExecution(orgId, connId, retried.getId()));
        assertEquals("PUBLISHED", retried.getDispatchStatus());
        assertEquals(2, retried.getDispatchAttemptCount());
    }

    @Test
    void authorizeExecutorDispatch_preDispatchDenialReturnsActualFailedObservedStatusAndNeverInvokesExecutor() {
        InfrastructureActionExecution exec = queuedExecutionWithValidSnapshot();
        wireEligibleDependencies(exec);

        PlatformTransactionManager localTx = mock(PlatformTransactionManager.class);
        when(localTx.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        InfrastructureActionExecutor spyExecutor = mock(InfrastructureActionExecutor.class);
        when(spyExecutor.supportedActionType()).thenReturn(InfrastructureActionType.START_EC2_INSTANCE);

        ActionExecutionWorkerService worker = buildWorkerService(List.of(spyExecutor), localTx);

        // Simulate execution claimed as RUNNING by worker-pre-deny, then execution disabled before dispatch auth
        exec.setExecutionStatus(InfrastructureActionExecutionStatus.RUNNING);
        exec.setWorkerId("worker-pre-deny");
        exec.setLeaseExpiresAt(now.plusMinutes(5));
        executionProperties.setEnabled(false);

        var auth = worker.authorizeExecutorDispatch(orgId, connId, execId, "worker-pre-deny", now);
        assertFalse(auth.authorized());
        assertTrue(auth.settledPreDispatchFailure());
        assertEquals(InfrastructureActionExecutionStatus.FAILED, auth.observedStatus());
        assertEquals(InfrastructureActionExecutionStatus.FAILED, exec.getExecutionStatus());
        verify(spyExecutor, org.mockito.Mockito.never()).execute(any());

        // End-to-end processExecutionMessage still returns REJECTED_POLICY_OR_DISABLED when pre-dispatch fails
        InfrastructureActionExecution exec2 = queuedExecutionWithValidSnapshot();
        wireEligibleDependencies(exec2);
        executionProperties.setEnabled(true);
        CloudConnection conn = cloudConnectionRepository.findByIdAndOrganizationId(connId, orgId).orElseThrow();
        when(executionRepository.save(any())).thenAnswer(inv -> {
            InfrastructureActionExecution saved = inv.getArgument(0);
            if (saved.getExecutionStatus() == InfrastructureActionExecutionStatus.RUNNING) {
                // Connection becomes ERROR between claim and dispatch authorization
                conn.setStatus("ERROR");
            }
            return saved;
        });

        ProcessingOutcome msgOutcome = worker.processExecutionMessage(
                ActionExecutionJobMessage.of(execId, orgId, connId), "worker-pre-deny-2");
        assertEquals(ProcessingOutcome.REJECTED_POLICY_OR_DISABLED, msgOutcome);
        assertEquals(InfrastructureActionExecutionStatus.FAILED, exec2.getExecutionStatus());
        verify(spyExecutor, org.mockito.Mockito.never()).execute(any());
    }

    @Test
    void dispatchPendingOutboxBatch_isolatesPerItemFailureAndProcessesRemainingCandidates() {
        ActionExecutionDispatchService dispatchService =
                new ActionExecutionDispatchService(executionRepository, rabbitTemplate, objectMapper);
        InfrastructureActionExecution badCandidate = queuedExecutionWithValidSnapshot();
        badCandidate.setId(UUID.randomUUID());
        InfrastructureActionExecution goodCandidate = queuedExecutionWithValidSnapshot();
        goodCandidate.setId(UUID.randomUUID());

        when(executionRepository.findRecoverableOutboxExecutions(any(), any(), any(), any()))
                .thenReturn(List.of(badCandidate, goodCandidate));
        when(executionRepository.findByIdAndOrganizationIdAndCloudConnectionIdForUpdate(badCandidate.getId(), orgId, connId))
                .thenThrow(new RuntimeException("Simulated transient DB lock timeout"));
        when(executionRepository.findByIdAndOrganizationIdAndCloudConnectionIdForUpdate(goodCandidate.getId(), orgId, connId))
                .thenReturn(Optional.of(goodCandidate));
        when(executionRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(rabbitTemplate.isConfirmListener()).thenReturn(true);
        when(rabbitTemplate.isReturnListener()).thenReturn(true);
        doAnswer(inv -> {
            CorrelationData cd = inv.getArgument(4);
            cd.getFuture().complete(new CorrelationData.Confirm(true, null));
            return null;
        }).when(rabbitTemplate).convertAndSend(
                any(String.class), any(String.class), any(String.class),
                any(MessagePostProcessor.class), any(CorrelationData.class));

        int published = dispatchService.dispatchPendingOutboxBatch(10);
        assertEquals(1, published);
        assertEquals("PUBLISHED", goodCandidate.getDispatchStatus());
        assertEquals(1, goodCandidate.getDispatchAttemptCount());
    }

    @Test
    void recoverExpiredLeases_isolatesFailingEarlyCandidateAndRecoversLaterCandidatesWithinAndAcrossBatches() {
        // 1. Within-batch isolation: failing early candidate does not prevent later pre/post-dispatch recovery
        InfrastructureActionExecution failingEarly = queuedExecutionWithValidSnapshot();
        UUID failingId = UUID.randomUUID();
        failingEarly.setId(failingId);
        failingEarly.setExecutionStatus(InfrastructureActionExecutionStatus.RUNNING);
        failingEarly.setLeaseExpiresAt(now.minusMinutes(10));

        InfrastructureActionExecution laterPreDispatch = queuedExecutionWithValidSnapshot();
        UUID laterPreId = UUID.randomUUID();
        laterPreDispatch.setId(laterPreId);
        laterPreDispatch.setExecutionStatus(InfrastructureActionExecutionStatus.RUNNING);
        laterPreDispatch.setLeaseExpiresAt(now.minusMinutes(5));
        laterPreDispatch.setExecutorDispatchedAt(null);

        InfrastructureActionExecution laterPostDispatch = queuedExecutionWithValidSnapshot();
        UUID laterPostId = UUID.randomUUID();
        laterPostDispatch.setId(laterPostId);
        laterPostDispatch.setExecutionStatus(InfrastructureActionExecutionStatus.RUNNING);
        laterPostDispatch.setLeaseExpiresAt(now.minusMinutes(4));
        OffsetDateTime dispatchedAt = now.minusMinutes(6);
        laterPostDispatch.setExecutorDispatchedAt(dispatchedAt);

        when(executionRepository.findByExecutionStatusAndLeaseExpiresAtLessThanEqualOrderByLeaseExpiresAtAscIdAsc(
                eq(InfrastructureActionExecutionStatus.RUNNING), any(), any()))
                .thenReturn(List.of(failingEarly, laterPreDispatch, laterPostDispatch));
        when(executionRepository.findByIdAndOrganizationIdAndCloudConnectionIdForUpdate(failingId, orgId, connId))
                .thenThrow(new RuntimeException("Simulated persistent lock/DB failure"));
        when(executionRepository.findByIdAndOrganizationIdAndCloudConnectionIdForUpdate(laterPreId, orgId, connId))
                .thenReturn(Optional.of(laterPreDispatch));
        when(executionRepository.findByIdAndOrganizationIdAndCloudConnectionIdForUpdate(laterPostId, orgId, connId))
                .thenReturn(Optional.of(laterPostDispatch));
        when(executionRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        ActionExecutionWorkerService workerService = buildWorkerService(List.of(), txManager);
        int recovered = workerService.recoverExpiredLeases(now);
        assertEquals(2, recovered);
        assertEquals(InfrastructureActionExecutionStatus.RUNNING, failingEarly.getExecutionStatus());
        assertEquals(InfrastructureActionExecutionStatus.FAILED, laterPreDispatch.getExecutionStatus());
        assertEquals(InfrastructureActionExecutionStatus.UNKNOWN, laterPostDispatch.getExecutionStatus());
        assertEquals(dispatchedAt, laterPostDispatch.getExecutorDispatchedAt());

        // 2. Across-batch anti-starvation: 100 failing early candidates in batch 1 do not starve batch 2
        java.util.List<InfrastructureActionExecution> fullFailingBatch = new java.util.ArrayList<>();
        for (int i = 0; i < ActionExecutionWorkerService.LEASE_RECOVERY_BATCH_SIZE; i++) {
            InfrastructureActionExecution bad = queuedExecutionWithValidSnapshot();
            UUID badId = UUID.randomUUID();
            bad.setId(badId);
            bad.setExecutionStatus(InfrastructureActionExecutionStatus.RUNNING);
            bad.setLeaseExpiresAt(now.minusMinutes(200 - i));
            fullFailingBatch.add(bad);
            when(executionRepository.findByIdAndOrganizationIdAndCloudConnectionIdForUpdate(badId, orgId, connId))
                    .thenThrow(new RuntimeException("Simulated poison row " + i));
        }

        InfrastructureActionExecution batch2Pre = queuedExecutionWithValidSnapshot();
        UUID batch2PreId = UUID.randomUUID();
        batch2Pre.setId(batch2PreId);
        batch2Pre.setExecutionStatus(InfrastructureActionExecutionStatus.RUNNING);
        batch2Pre.setLeaseExpiresAt(now.minusMinutes(2));
        batch2Pre.setExecutorDispatchedAt(null);

        InfrastructureActionExecution batch2Post = queuedExecutionWithValidSnapshot();
        UUID batch2PostId = UUID.randomUUID();
        batch2Post.setId(batch2PostId);
        batch2Post.setExecutionStatus(InfrastructureActionExecutionStatus.RUNNING);
        batch2Post.setLeaseExpiresAt(now.minusMinutes(1));
        OffsetDateTime batch2DispatchedAt = now.minusMinutes(3);
        batch2Post.setExecutorDispatchedAt(batch2DispatchedAt);

        when(executionRepository.findByExecutionStatusAndLeaseExpiresAtLessThanEqualOrderByLeaseExpiresAtAscIdAsc(
                eq(InfrastructureActionExecutionStatus.RUNNING), any(), any()))
                .thenReturn(fullFailingBatch);
        InfrastructureActionExecution lastInBatch1 = fullFailingBatch.get(fullFailingBatch.size() - 1);
        when(executionRepository.findExpiredLeasesAfterCursor(
                eq(InfrastructureActionExecutionStatus.RUNNING),
                any(),
                eq(lastInBatch1.getLeaseExpiresAt()),
                eq(lastInBatch1.getId()),
                any()))
                .thenReturn(List.of(batch2Pre, batch2Post));
        when(executionRepository.findByIdAndOrganizationIdAndCloudConnectionIdForUpdate(batch2PreId, orgId, connId))
                .thenReturn(Optional.of(batch2Pre));
        when(executionRepository.findByIdAndOrganizationIdAndCloudConnectionIdForUpdate(batch2PostId, orgId, connId))
                .thenReturn(Optional.of(batch2Post));

        int batchRecovered = workerService.recoverExpiredLeases(now);
        assertEquals(2, batchRecovered);
        assertEquals(InfrastructureActionExecutionStatus.FAILED, batch2Pre.getExecutionStatus());
        assertEquals(InfrastructureActionExecutionStatus.UNKNOWN, batch2Post.getExecutionStatus());
        assertEquals(batch2DispatchedAt, batch2Post.getExecutorDispatchedAt());
    }
}
