package com.infraxen.cloud.service.impl;

import com.infraxen.cloud.actions.ActionExecutionExecutorRegistry;
import com.infraxen.cloud.actions.ActionExecutionRecoveryProperties;
import com.infraxen.cloud.actions.AwsActionExecutionProperties;
import com.infraxen.cloud.actions.AwsExecutionCredentialProvider;
import com.infraxen.cloud.actions.AwsExecutionOutcomeVerifier;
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
import com.infraxen.cloud.actions.ReconciliationEvidence;
import com.infraxen.cloud.actions.ReconciliationEvidence.ReconciliationOutcome;
import com.infraxen.cloud.dto.InfrastructureActionExecutionRequest;
import com.infraxen.cloud.dto.InfrastructureActionExecutionResponse;
import com.infraxen.cloud.entity.CloudConnection;
import com.infraxen.cloud.entity.CloudResource;
import com.infraxen.cloud.entity.InfrastructureActionExecution;
import com.infraxen.cloud.entity.InfrastructureActionRequest;
import com.infraxen.cloud.messaging.ActionExecutionDispatchService;
import com.infraxen.cloud.messaging.ActionExecutionJobMessage;
import com.infraxen.cloud.messaging.ActionExecutionRabbitConfig;
import com.infraxen.cloud.messaging.ActionExecutionWorkerService;
import com.infraxen.cloud.messaging.ActionExecutionWorkerService.ProcessingOutcome;
import com.infraxen.cloud.repository.CloudConnectionRepository;
import com.infraxen.cloud.repository.CloudResourceRelationshipRepository;
import com.infraxen.cloud.repository.CloudResourceRepository;
import com.infraxen.cloud.repository.InfrastructureActionAuditEventRepository;
import com.infraxen.cloud.repository.InfrastructureActionExecutionRepository;
import com.infraxen.cloud.repository.InfrastructureActionRequestRepository;
import com.infraxen.cloud.service.InfrastructureActionExecutionPersistenceService;
import com.infraxen.cloud.service.InfrastructureActionRequestService;
import com.infraxen.organization.entity.Organization;
import com.infraxen.organization.entity.OrganizationMembership;
import com.infraxen.organization.entity.OrganizationRole;
import com.infraxen.organization.repository.OrganizationMembershipRepository;
import com.infraxen.organization.repository.OrganizationRepository;
import com.infraxen.organization.service.OrganizationAuthorizationService;
import com.infraxen.user.entity.User;
import com.infraxen.user.repository.UserRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.env.Environment;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import software.amazon.awssdk.auth.credentials.AwsSessionCredentials;
import software.amazon.awssdk.core.client.config.ClientOverrideConfiguration;
import software.amazon.awssdk.services.ec2.Ec2Client;
import software.amazon.awssdk.services.ec2.Ec2ClientBuilder;
import software.amazon.awssdk.services.ec2.model.DescribeInstancesRequest;
import software.amazon.awssdk.services.ec2.model.DescribeInstancesResponse;
import software.amazon.awssdk.services.ec2.model.Instance;
import software.amazon.awssdk.services.ec2.model.InstanceState;
import software.amazon.awssdk.services.ec2.model.InstanceStateName;
import software.amazon.awssdk.services.ec2.model.Reservation;

import java.nio.charset.StandardCharsets;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@SpringBootTest
class InfrastructureActionExecutionIntegrationTest {

    @Autowired
    private OrganizationRepository organizationRepository;

    @Autowired
    private OrganizationMembershipRepository membershipRepository;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private CloudConnectionRepository cloudConnectionRepository;

    @Autowired
    private CloudResourceRepository cloudResourceRepository;

    @Autowired
    private CloudResourceRelationshipRepository relationshipRepository;

    @Autowired
    private OrganizationAuthorizationService authorizationService;

    @Autowired
    private InfrastructureActionRequestRepository actionRequestRepository;

    @Autowired
    private InfrastructureActionExecutionRepository executionRepository;

    @Autowired
    private InfrastructureActionExecutionPersistenceService persistenceService;

    @Autowired
    private InfrastructureActionRegistry actionRegistry;

    @Autowired
    private InfrastructureActionApprovalPolicy approvalPolicy;

    @Autowired
    private InfrastructureActionDryRunEngine dryRunEngine;

    @Autowired
    private InfrastructureActionParameterSanitizer parameterSanitizer;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private ActionExecutionReconciliationService reconciliationService;

    @Autowired
    private ActionExecutionAuditService auditService;

    @Autowired
    private InfrastructureActionAuditEventRepository auditEventRepository;

    @Autowired
    private InfrastructureActionRequestService actionRequestService;

    @Autowired
    private ActionExecutionDispatchService dispatchService;

    @Autowired
    private RabbitTemplate rabbitTemplate;

    @Autowired
    private Environment environment;

    @Autowired
    private InfrastructureActionExecutionProperties executionProperties;

    @Autowired
    private ActionExecutionRecoveryProperties recoveryProperties;

    private final List<UUID> createdOrgIds = new ArrayList<>();
    private final List<UUID> createdUserIds = new ArrayList<>();

    @AfterEach
    void cleanUpTestRows() {
        for (UUID orgId : createdOrgIds) {
            jdbcTemplate.update("DELETE FROM infrastructure_action_audit_events WHERE organization_id = ?", orgId);
            jdbcTemplate.update("DELETE FROM infrastructure_action_executions WHERE organization_id = ?", orgId);
            jdbcTemplate.update("DELETE FROM infrastructure_action_requests WHERE organization_id = ?", orgId);
            jdbcTemplate.update("DELETE FROM cloud_resources WHERE cloud_connection_id IN (SELECT id FROM cloud_connections WHERE organization_id = ?)", orgId);
            jdbcTemplate.update("DELETE FROM cloud_connections WHERE organization_id = ?", orgId);
            jdbcTemplate.update("DELETE FROM organization_memberships WHERE organization_id = ?", orgId);
            jdbcTemplate.update("DELETE FROM organizations WHERE id = ?", orgId);
        }
        createdOrgIds.clear();
        for (UUID userId : createdUserIds) {
            jdbcTemplate.update("DELETE FROM users WHERE id = ?", userId);
        }
        createdUserIds.clear();
    }

    @Test
    void v18Persistence_enforcesPostgresConstraintsIdempotencyAndLifecycle() {
        TestFixture f = createApprovedFixture();

        var created = persistenceService.createQueuedExecution(
                f.approver().getId(), f.snapshot(), f.connection(), "pg-idem-1");
        assertNotNull(created.executionId());
        assertEquals(InfrastructureActionExecutionStatus.QUEUED, created.executionStatus());

        var reused = persistenceService.createQueuedExecution(
                f.approver().getId(), f.snapshot(), f.connection(), "pg-idem-1");
        assertEquals(created.executionId(), reused.executionId());

        assertThrows(ResponseStatusException.class,
                () -> persistenceService.createQueuedExecution(
                        f.approver().getId(), f.snapshot(), f.connection(), "pg-idem-2"));

        var claimed = persistenceService.claimQueuedExecution(
                f.org().getId(), f.connection().getId(), created.executionId(),
                "worker-pg-1", OffsetDateTime.now().plusMinutes(5));
        assertEquals(InfrastructureActionExecutionStatus.RUNNING, claimed.executionStatus());
        assertEquals(1, claimed.attemptCount());

        InfrastructureActionExecution persisted = executionRepository
                .findByIdAndOrganizationIdAndCloudConnectionId(
                        created.executionId(), f.org().getId(), f.connection().getId())
                .orElseThrow();
        assertEquals(f.snapshot().canonicalDigest(), persisted.getSnapshotDigest());
        assertEquals("PENDING", persisted.getDispatchStatus());
    }

    @Test
    void testA_concurrentDuplicateWorkerClaims_onlyOneClaimsAndExecutesInPostgres() throws Exception {
        TestFixture f = createApprovedFixture();
        var created = persistenceService.createQueuedExecution(
                f.approver().getId(), f.snapshot(), f.connection(), "pg-dup-claim");

        AtomicInteger executorInvocations = new AtomicInteger();
        ActionExecutionWorkerService workerService = buildTestWorkerService(executorInvocations);
        ActionExecutionJobMessage msg = ActionExecutionJobMessage.of(
                created.executionId(), f.org().getId(), f.connection().getId());

        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch go = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<ProcessingOutcome> f1 = pool.submit(() -> {
                ready.countDown();
                assertTrue(go.await(5, TimeUnit.SECONDS));
                return workerService.processExecutionMessage(msg, "pg-worker-1");
            });
            Future<ProcessingOutcome> f2 = pool.submit(() -> {
                ready.countDown();
                assertTrue(go.await(5, TimeUnit.SECONDS));
                return workerService.processExecutionMessage(msg, "pg-worker-2");
            });

            assertTrue(ready.await(5, TimeUnit.SECONDS));
            go.countDown();

            List<ProcessingOutcome> outcomes = List.of(
                    f1.get(15, TimeUnit.SECONDS),
                    f2.get(15, TimeUnit.SECONDS)
            );
            assertTrue(outcomes.contains(ProcessingOutcome.EXECUTED));
            assertTrue(outcomes.contains(ProcessingOutcome.DUPLICATE_IGNORED));
            assertEquals(1, executorInvocations.get());

            InfrastructureActionExecution persisted = executionRepository
                    .findByIdAndOrganizationIdAndCloudConnectionId(
                            created.executionId(), f.org().getId(), f.connection().getId())
                    .orElseThrow();
            assertEquals(InfrastructureActionExecutionStatus.SUCCEEDED, persisted.getExecutionStatus());
            assertEquals(1, persisted.getAttemptCount());
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void testB_concurrentCreationAndWorkerClaim_canonicalLockOrderPreventsDeadlock() throws Exception {
        TestFixture f = createApprovedFixture();
        var created = persistenceService.createQueuedExecution(
                f.approver().getId(), f.snapshot(), f.connection(), "pg-lock-order-1");

        AtomicInteger executorInvocations = new AtomicInteger();
        ActionExecutionWorkerService workerService = buildTestWorkerService(executorInvocations);
        ActionExecutionJobMessage msg = ActionExecutionJobMessage.of(
                created.executionId(), f.org().getId(), f.connection().getId());

        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch go = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<String> createFuture = pool.submit(() -> {
                ready.countDown();
                assertTrue(go.await(5, TimeUnit.SECONDS));
                try {
                    persistenceService.createQueuedExecution(
                            f.approver().getId(), f.snapshot(), f.connection(), "pg-lock-order-2");
                    return "CREATED";
                } catch (ResponseStatusException ex) {
                    return ex.getStatusCode() == HttpStatus.CONFLICT ? "CONFLICT" : "OTHER";
                }
            });
            Future<ProcessingOutcome> claimFuture = pool.submit(() -> {
                ready.countDown();
                assertTrue(go.await(5, TimeUnit.SECONDS));
                return workerService.processExecutionMessage(msg, "pg-lock-worker");
            });

            assertTrue(ready.await(5, TimeUnit.SECONDS));
            go.countDown();

            assertEquals("CONFLICT", createFuture.get(15, TimeUnit.SECONDS));
            assertEquals(ProcessingOutcome.EXECUTED, claimFuture.get(15, TimeUnit.SECONDS));
            assertEquals(1, executorInvocations.get());

            InfrastructureActionExecution persisted = executionRepository
                    .findByIdAndOrganizationIdAndCloudConnectionId(
                            created.executionId(), f.org().getId(), f.connection().getId())
                    .orElseThrow();
            assertEquals(InfrastructureActionExecutionStatus.SUCCEEDED, persisted.getExecutionStatus());
            assertEquals(1, persisted.getAttemptCount());
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void testC_concurrentDuplicateExecutionCreation_enforcesIdempotencyAndSingleRecord() throws Exception {
        TestFixture f = createApprovedFixture();

        CountDownLatch ready = new CountDownLatch(3);
        CountDownLatch go = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(3);
        try {
            List<Future<UUID>> futures = new ArrayList<>();
            for (int i = 0; i < 3; i++) {
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    assertTrue(go.await(5, TimeUnit.SECONDS));
                    InfrastructureActionExecutionResponse resp = persistenceService.createQueuedExecution(
                            f.approver().getId(), f.snapshot(), f.connection(), "pg-same-key");
                    return resp.executionId();
                }));
            }
            assertTrue(ready.await(5, TimeUnit.SECONDS));
            go.countDown();

            UUID firstId = futures.get(0).get(15, TimeUnit.SECONDS);
            assertEquals(firstId, futures.get(1).get(15, TimeUnit.SECONDS));
            assertEquals(firstId, futures.get(2).get(15, TimeUnit.SECONDS));

            Integer count = jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM infrastructure_action_executions WHERE organization_id = ? AND action_request_id = ?",
                    Integer.class,
                    f.org().getId(),
                    f.request().getId()
            );
            assertEquals(1, count);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void testD_transactionRollbackDuringClaim_leavesExecutionQueuedAndClaimable() {
        TestFixture f = createApprovedFixture();
        var created = persistenceService.createQueuedExecution(
                f.approver().getId(), f.snapshot(), f.connection(), "pg-rollback-1");

        TransactionTemplate template = new TransactionTemplate(transactionManager);
        template.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        assertThrows(IllegalStateException.class, () -> template.execute(status -> {
            persistenceService.claimQueuedExecution(
                    f.org().getId(), f.connection().getId(), created.executionId(),
                    "worker-rollback", OffsetDateTime.now().plusMinutes(5));
            throw new IllegalStateException("Simulated mid-transaction failure");
        }));

        InfrastructureActionExecution afterRollback = executionRepository
                .findByIdAndOrganizationIdAndCloudConnectionId(
                        created.executionId(), f.org().getId(), f.connection().getId())
                .orElseThrow();
        assertEquals(InfrastructureActionExecutionStatus.QUEUED, afterRollback.getExecutionStatus());
        assertEquals(0, afterRollback.getAttemptCount());

        var claimed = persistenceService.claimQueuedExecution(
                f.org().getId(), f.connection().getId(), created.executionId(),
                "worker-retry", OffsetDateTime.now().plusMinutes(5));
        assertEquals(InfrastructureActionExecutionStatus.RUNNING, claimed.executionStatus());
        assertEquals(1, claimed.attemptCount());
    }

    @Test
    void v21ExecutionAuditAndUnknownReconciliation_persistsAndDeduplicatesInPostgres() {
        TestFixture f = createApprovedFixture();
        var created = persistenceService.createQueuedExecution(
                f.approver().getId(), f.snapshot(), f.connection(), "pg-audit-1");
        persistenceService.claimQueuedExecution(
                f.org().getId(), f.connection().getId(), created.executionId(),
                "worker-audit-1", OffsetDateTime.now().plusMinutes(5));
        persistenceService.recordExecutionOutcome(
                f.org().getId(), f.connection().getId(), created.executionId(),
                new InfrastructureActionExecutionResult(
                        InfrastructureActionExecutionStatus.UNKNOWN,
                        "OUTCOME_UNKNOWN",
                        "NETWORK_TIMEOUT",
                        "Timed out after dispatch",
                        Map.of()
                )
        );

        // Caller-supplied manual evidence must NOT transition UNKNOWN -> SUCCEEDED
        var stillUnknown = reconciliationService.reconcileUnknownExecution(
                f.approver().getId(),
                f.org().getId(),
                f.connection().getId(),
                created.executionId(),
                new ReconciliationEvidence(
                        ReconciliationOutcome.CONFIRMED_SUCCEEDED,
                        "MANUAL_AWS_CONSOLE",
                        "running",
                        "Verified running in console",
                        OffsetDateTime.now().minusSeconds(10),
                        Map.of()
                )
        );
        assertEquals(InfrastructureActionExecutionStatus.UNKNOWN, stillUnknown.executionStatus());

        // Without configured AWS credentials, trusted verification also fails closed and preserves UNKNOWN
        var unverified = reconciliationService.reconcileUnknownExecutionWithAwsVerification(
                f.approver().getId(),
                f.org().getId(),
                f.connection().getId(),
                created.executionId()
        );
        assertEquals(InfrastructureActionExecutionStatus.UNKNOWN, unverified.executionStatus());

        var auditPage = reconciliationService.getExecutionAuditEvents(
                f.approver().getId(), f.org().getId(), f.connection().getId(), created.executionId(), 0, 20);
        assertEquals(6, auditPage.content().size());
        assertEquals("EXECUTION_QUEUED", auditPage.content().get(0).eventType().name());
        assertEquals("EXECUTION_STARTED", auditPage.content().get(1).eventType().name());
        assertEquals("EXECUTION_UNKNOWN", auditPage.content().get(2).eventType().name());
        assertEquals("EXECUTION_RECONCILIATION_FAILED", auditPage.content().get(3).eventType().name());
        assertEquals("EXECUTION_RECONCILIATION_STARTED", auditPage.content().get(4).eventType().name());
        assertEquals("EXECUTION_RECONCILIATION_FAILED", auditPage.content().get(5).eventType().name());
    }

    private ActionExecutionWorkerService buildTestWorkerService(AtomicInteger executorInvocations) {
        InfrastructureActionExecutionProperties testProps = new InfrastructureActionExecutionProperties();
        testProps.setEnabled(true);
        testProps.setAllowedActionTypes(Set.of(InfrastructureActionType.START_EC2_INSTANCE));

        InfrastructureActionFreshnessRevalidator revalidator = new InfrastructureActionFreshnessRevalidator(
                actionRegistry, approvalPolicy, dryRunEngine, testProps);

        var delegate = new MockInfrastructureActionExecutor(
                InfrastructureActionType.START_EC2_INSTANCE, MockOutcomeMode.SIMULATED_SUCCESS);
        InfrastructureActionExecutor countingMock = new InfrastructureActionExecutor() {
            @Override
            public InfrastructureActionType supportedActionType() {
                return delegate.supportedActionType();
            }

            @Override
            public InfrastructureActionExecutionResult execute(InfrastructureActionExecutionCommand command) {
                executorInvocations.incrementAndGet();
                return delegate.execute(command);
            }
        };

        return new ActionExecutionWorkerService(
                executionRepository,
                actionRequestRepository,
                cloudConnectionRepository,
                cloudResourceRepository,
                relationshipRepository,
                authorizationService,
                persistenceService,
                actionRegistry,
                new ActionExecutionExecutorRegistry(List.of(countingMock)),
                testProps,
                revalidator,
                transactionManager
        );
    }

    private TestFixture createApprovedFixture() {
        User requester = new User();
        requester.setName("Requester");
        requester.setEmail("req-it-" + UUID.randomUUID() + "@infraxen.io");
        requester.setPasswordHash("hashed");
        requester = userRepository.save(requester);
        createdUserIds.add(requester.getId());

        User approver = new User();
        approver.setName("Approver");
        approver.setEmail("app-it-" + UUID.randomUUID() + "@infraxen.io");
        approver.setPasswordHash("hashed");
        approver = userRepository.save(approver);
        createdUserIds.add(approver.getId());

        Organization org = new Organization();
        org.setName("Exec Org " + UUID.randomUUID());
        org.setSlug("exec-org-" + UUID.randomUUID());
        org = organizationRepository.save(org);
        createdOrgIds.add(org.getId());

        OrganizationMembership m1 = new OrganizationMembership();
        m1.setUserId(requester.getId());
        m1.setOrganizationId(org.getId());
        m1.setRole(OrganizationRole.ADMIN);
        membershipRepository.save(m1);

        OrganizationMembership m2 = new OrganizationMembership();
        m2.setUserId(approver.getId());
        m2.setOrganizationId(org.getId());
        m2.setRole(OrganizationRole.ADMIN);
        membershipRepository.save(m2);

        CloudConnection conn = new CloudConnection();
        conn.setOrganizationId(org.getId());
        conn.setCreatedByUserId(requester.getId());
        conn.setProvider("AWS");
        conn.setConnectionName("AWS Sandbox");
        conn.setRoleArn("arn:aws:iam::123456789012:role/InfraXenTest-" + UUID.randomUUID());
        conn.setExternalId("ext-" + UUID.randomUUID());
        conn.setRegion("ap-south-1");
        conn.setAccountId("123456789012");
        conn.setStatus("ACTIVE");
        conn.setSyncStatus("SUCCESS");
        conn.setLastSuccessfulSyncAt(OffsetDateTime.now().minusMinutes(5));
        conn = cloudConnectionRepository.save(conn);

        CloudResource res = new CloudResource();
        res.setCloudConnectionId(conn.getId());
        res.setProvider("AWS");
        res.setRegion("ap-south-1");
        res.setResourceType("EC2_INSTANCE");
        res.setExternalResourceId("i-0123456789abcdef0");
        res.setResourceName("test-ec2");
        res.setStatus("stopped");
        res.setLifecycleStatus("ACTIVE");
        res.setDetails(Map.of("state", "stopped"));
        res = cloudResourceRepository.save(res);

        InfrastructureActionRequest req = new InfrastructureActionRequest();
        req.setOrganizationId(org.getId());
        req.setCloudConnectionId(conn.getId());
        req.setTargetResourceId(res.getId());
        req.setTargetExternalResourceId(res.getExternalResourceId());
        req.setTargetResourceType("EC2_INSTANCE");
        req.setActionType(InfrastructureActionType.START_EC2_INSTANCE);
        req.setRequestedByUserId(requester.getId());
        req.setPlanStatus(InfrastructureActionStatus.VALIDATED_DRY_RUN);
        req.setLifecycleStatus(InfrastructureActionLifecycleStatus.PLANNED);
        req.setApprovalRequired(true);
        req.setApprovalStatus(InfrastructureActionApprovalStatus.APPROVED);
        req.setMinimumApproverRole(OrganizationRole.ADMIN);
        req.setMinimumExecutorRole(OrganizationRole.ADMIN);
        req.setDecidedByUserId(approver.getId());
        req.setDecidedAt(OffsetDateTime.now().minusMinutes(1));
        req.setExpiresAt(OffsetDateTime.now().plusHours(12));
        req.setSummary("Start EC2");
        req = actionRequestRepository.save(req);

        InfrastructureActionExecutionSnapshot snapshot = InfrastructureActionExecutionSnapshot.fromPersistedRequest(
                req,
                actionRegistry.getDescriptor(InfrastructureActionType.START_EC2_INSTANCE),
                parameterSanitizer,
                conn,
                OffsetDateTime.now()
        );

        return new TestFixture(org, requester, approver, conn, res, req, snapshot);
    }

    @Test
    void chunk64_postgresLeaseRecoveryWinsRace_dispatchAuthDeniedAndNoDispatchMarkerSet() {
        TestFixture f = createApprovedFixture();
        var created = persistenceService.createQueuedExecution(
                f.approver().getId(), f.snapshot(), f.connection(), "pg-race-recovery-wins");
        persistenceService.claimQueuedExecution(
                f.org().getId(), f.connection().getId(), created.executionId(),
                "worker-race-1", OffsetDateTime.now().minusSeconds(10));

        InfrastructureActionExecutionProperties enabledProps = new InfrastructureActionExecutionProperties();
        enabledProps.setEnabled(true);
        enabledProps.setAllowedActionTypes(Set.of(InfrastructureActionType.START_EC2_INSTANCE));

        ActionExecutionWorkerService workerService = new ActionExecutionWorkerService(
                executionRepository,
                actionRequestRepository,
                cloudConnectionRepository,
                cloudResourceRepository,
                relationshipRepository,
                authorizationService,
                persistenceService,
                actionRegistry,
                new ActionExecutionExecutorRegistry(List.of()),
                enabledProps,
                new InfrastructureActionFreshnessRevalidator(
                        actionRegistry,
                        new InfrastructureActionApprovalPolicy(),
                        new InfrastructureActionDryRunEngine(),
                        enabledProps),
                transactionManager
        );

        int recovered = workerService.recoverExpiredLeases(OffsetDateTime.now());
        org.junit.jupiter.api.Assertions.assertEquals(1, recovered);

        var auth = workerService.authorizeExecutorDispatch(
                f.org().getId(), f.connection().getId(), created.executionId(),
                "worker-race-1", OffsetDateTime.now());
        org.junit.jupiter.api.Assertions.assertFalse(auth.authorized());
        org.junit.jupiter.api.Assertions.assertEquals(InfrastructureActionExecutionStatus.FAILED, auth.observedStatus());

        InfrastructureActionExecution persisted = executionRepository.findById(created.executionId()).orElseThrow();
        org.junit.jupiter.api.Assertions.assertEquals(InfrastructureActionExecutionStatus.FAILED, persisted.getExecutionStatus());
        org.junit.jupiter.api.Assertions.assertNull(persisted.getExecutorDispatchedAt());
    }

    @Test
    void chunk64_postgresDispatchAuthWinsFirst_recoverySeesMarkerAndMarksUnknownNotFailed() {
        TestFixture f = createApprovedFixture();
        var created = persistenceService.createQueuedExecution(
                f.approver().getId(), f.snapshot(), f.connection(), "pg-race-dispatch-wins");
        persistenceService.claimQueuedExecution(
                f.org().getId(), f.connection().getId(), created.executionId(),
                "worker-race-2", OffsetDateTime.now().plusMinutes(5));

        InfrastructureActionExecutionProperties enabledProps = new InfrastructureActionExecutionProperties();
        enabledProps.setEnabled(true);
        enabledProps.setAllowedActionTypes(Set.of(InfrastructureActionType.START_EC2_INSTANCE));

        ActionExecutionWorkerService workerService = new ActionExecutionWorkerService(
                executionRepository,
                actionRequestRepository,
                cloudConnectionRepository,
                cloudResourceRepository,
                relationshipRepository,
                authorizationService,
                persistenceService,
                actionRegistry,
                new ActionExecutionExecutorRegistry(List.of()),
                enabledProps,
                new InfrastructureActionFreshnessRevalidator(
                        actionRegistry,
                        new InfrastructureActionApprovalPolicy(),
                        new InfrastructureActionDryRunEngine(),
                        enabledProps),
                transactionManager
        );

        var auth = workerService.authorizeExecutorDispatch(
                f.org().getId(), f.connection().getId(), created.executionId(),
                "worker-race-2", OffsetDateTime.now());
        org.junit.jupiter.api.Assertions.assertTrue(auth.authorized());

        int recovered = workerService.recoverExpiredLeases(OffsetDateTime.now().plusMinutes(10));
        org.junit.jupiter.api.Assertions.assertEquals(1, recovered);

        InfrastructureActionExecution persisted = executionRepository.findById(created.executionId()).orElseThrow();
        org.junit.jupiter.api.Assertions.assertEquals(InfrastructureActionExecutionStatus.UNKNOWN, persisted.getExecutionStatus());
        org.junit.jupiter.api.Assertions.assertNotNull(persisted.getExecutorDispatchedAt());
    }

    @Test
    void chunk64_1_concurrentRecoveryAcquiresLockFirst_blocksDispatchAuthAndZeroExecutorInvocations() throws Exception {
        TestFixture f = createApprovedFixture();
        var created = persistenceService.createQueuedExecution(
                f.approver().getId(), f.snapshot(), f.connection(), "pg-concurrent-rec-first");

        CountDownLatch claimCommitted = new CountDownLatch(1);
        CountDownLatch recoveryLocked = new CountDownLatch(1);
        CountDownLatch allowRecoveryCommit = new CountDownLatch(1);
        AtomicInteger recoveryPid = new AtomicInteger();
        AtomicInteger dispatchAuthPid = new AtomicInteger();
        AtomicInteger executorInvocations = new AtomicInteger();

        // Worker PlatformTransactionManager wrapper: commits TX 1 (claim), then waits for
        // real recoverExpiredLeases() to hold the PostgreSQL lock before entering TX 2 (authorizeExecutorDispatch).
        AtomicInteger workerTxCount = new AtomicInteger();
        PlatformTransactionManager workerTxManager = new PlatformTransactionManager() {
            @Override
            public org.springframework.transaction.TransactionStatus getTransaction(
                    org.springframework.transaction.TransactionDefinition definition) {
                var status = transactionManager.getTransaction(definition);
                int txNum = workerTxCount.incrementAndGet();
                if (txNum == 2) {
                    try {
                        assertTrue(recoveryLocked.await(10, TimeUnit.SECONDS),
                                "Timed out waiting for real recoverExpiredLeases() to acquire row lock");
                    } catch (InterruptedException ex) {
                        Thread.currentThread().interrupt();
                        throw new IllegalStateException(ex);
                    }
                    Integer pid = jdbcTemplate.queryForObject("SELECT pg_backend_pid()", Integer.class);
                    dispatchAuthPid.set(pid != null ? pid : 0);
                }
                return status;
            }

            @Override
            public void commit(org.springframework.transaction.TransactionStatus status) {
                transactionManager.commit(status);
                if (workerTxCount.get() == 1) {
                    claimCommitted.countDown();
                }
            }

            @Override
            public void rollback(org.springframework.transaction.TransactionStatus status) {
                transactionManager.rollback(status);
            }
        };

        // Recovery PlatformTransactionManager wrapper on real recoverExpiredLeases() service:
        // captures real recovery transaction PID and pauses right before commit while holding FOR UPDATE lock.
        PlatformTransactionManager recoveryTxManager = new PlatformTransactionManager() {
            @Override
            public org.springframework.transaction.TransactionStatus getTransaction(
                    org.springframework.transaction.TransactionDefinition definition) {
                var status = transactionManager.getTransaction(definition);
                Integer pid = jdbcTemplate.queryForObject("SELECT pg_backend_pid()", Integer.class);
                recoveryPid.set(pid != null ? pid : 0);
                return status;
            }

            @Override
            public void commit(org.springframework.transaction.TransactionStatus status) {
                recoveryLocked.countDown();
                try {
                    assertTrue(allowRecoveryCommit.await(10, TimeUnit.SECONDS),
                            "Timed out waiting to commit real recoverExpiredLeases() transaction");
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException(ex);
                }
                transactionManager.commit(status);
            }

            @Override
            public void rollback(org.springframework.transaction.TransactionStatus status) {
                transactionManager.rollback(status);
            }
        };

        ActionExecutionWorkerService workerService = buildEnabledTestWorkerService(executorInvocations, workerTxManager);
        ActionExecutionWorkerService recoveryService = buildEnabledTestWorkerService(new AtomicInteger(), recoveryTxManager);
        ActionExecutionJobMessage msg = ActionExecutionJobMessage.of(
                created.executionId(), f.org().getId(), f.connection().getId());

        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<ProcessingOutcome> workerFuture = pool.submit(() ->
                    workerService.processExecutionMessage(msg, "worker-conc-1"));

            Future<Integer> recoveryFuture = pool.submit(() -> {
                assertTrue(claimCommitted.await(10, TimeUnit.SECONDS),
                        "Timed out waiting for worker claim TX 1 to commit");
                return recoveryService.recoverExpiredLeases(OffsetDateTime.now().plusMinutes(10));
            });

            assertTrue(recoveryLocked.await(10, TimeUnit.SECONDS), "Real recoverExpiredLeases() did not acquire lock in time");
            waitForPostgresBlockingRelationship(recoveryPid.get(), dispatchAuthPid);
            allowRecoveryCommit.countDown();

            assertEquals(1, recoveryFuture.get(15, TimeUnit.SECONDS));
            ProcessingOutcome workerOutcome = workerFuture.get(15, TimeUnit.SECONDS);
            assertEquals(ProcessingOutcome.DUPLICATE_IGNORED, workerOutcome);
            assertTrue(recoveryPid.get() > 0 && dispatchAuthPid.get() > 0
                            && recoveryPid.get() != dispatchAuthPid.get(),
                    "Expected distinct transaction PostgreSQL PIDs, got recoveryPid=" + recoveryPid.get()
                            + " dispatchAuthPid=" + dispatchAuthPid.get());

            assertEquals(0, executorInvocations.get());
            InfrastructureActionExecution persisted = executionRepository.findById(created.executionId()).orElseThrow();
            assertEquals(InfrastructureActionExecutionStatus.FAILED, persisted.getExecutionStatus());
            org.junit.jupiter.api.Assertions.assertNull(persisted.getExecutorDispatchedAt());
        } finally {
            claimCommitted.countDown();
            recoveryLocked.countDown();
            allowRecoveryCommit.countDown();
            pool.shutdownNow();
        }
    }

    @Test
    void chunk64_1_concurrentDispatchAuthAcquiresLockFirst_recoverySeesMarkerAndMarksUnknown() throws Exception {
        TestFixture f = createApprovedFixture();
        var created = persistenceService.createQueuedExecution(
                f.approver().getId(), f.snapshot(), f.connection(), "pg-concurrent-disp-first");
        persistenceService.claimQueuedExecution(
                f.org().getId(), f.connection().getId(), created.executionId(),
                "worker-conc-2", OffsetDateTime.now().plusMinutes(5));

        CountDownLatch dispatchLocked = new CountDownLatch(1);
        CountDownLatch allowDispatchCommit = new CountDownLatch(1);
        AtomicInteger dispatchPid = new AtomicInteger();
        AtomicInteger recoveryPid = new AtomicInteger();

        // Dispatch PlatformTransactionManager wrapper on real authorizeExecutorDispatch():
        // captures dispatch transaction PID and pauses right before commit while holding FOR UPDATE lock.
        PlatformTransactionManager dispatchTxManager = new PlatformTransactionManager() {
            @Override
            public org.springframework.transaction.TransactionStatus getTransaction(
                    org.springframework.transaction.TransactionDefinition definition) {
                var status = transactionManager.getTransaction(definition);
                Integer pid = jdbcTemplate.queryForObject("SELECT pg_backend_pid()", Integer.class);
                dispatchPid.set(pid != null ? pid : 0);
                return status;
            }

            @Override
            public void commit(org.springframework.transaction.TransactionStatus status) {
                dispatchLocked.countDown();
                try {
                    assertTrue(allowDispatchCommit.await(10, TimeUnit.SECONDS),
                            "Timed out waiting to commit real authorizeExecutorDispatch() transaction");
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException(ex);
                }
                transactionManager.commit(status);
            }

            @Override
            public void rollback(org.springframework.transaction.TransactionStatus status) {
                transactionManager.rollback(status);
            }
        };

        // Recovery PlatformTransactionManager wrapper on real recoverExpiredLeases():
        PlatformTransactionManager recoveryTxManager = new PlatformTransactionManager() {
            @Override
            public org.springframework.transaction.TransactionStatus getTransaction(
                    org.springframework.transaction.TransactionDefinition definition) {
                var status = transactionManager.getTransaction(definition);
                Integer pid = jdbcTemplate.queryForObject("SELECT pg_backend_pid()", Integer.class);
                recoveryPid.set(pid != null ? pid : 0);
                return status;
            }

            @Override
            public void commit(org.springframework.transaction.TransactionStatus status) {
                transactionManager.commit(status);
            }

            @Override
            public void rollback(org.springframework.transaction.TransactionStatus status) {
                transactionManager.rollback(status);
            }
        };

        ActionExecutionWorkerService dispatchWorkerService = buildEnabledTestWorkerService(
                new AtomicInteger(), dispatchTxManager);
        ActionExecutionWorkerService recoveryWorkerService = buildEnabledTestWorkerService(
                new AtomicInteger(), recoveryTxManager);

        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<ActionExecutionWorkerService.DispatchAuthorizationResult> dispatchFuture = pool.submit(() ->
                    dispatchWorkerService.authorizeExecutorDispatch(
                            f.org().getId(), f.connection().getId(), created.executionId(),
                            "worker-conc-2", OffsetDateTime.now()));

            Future<Integer> recoveryFuture = pool.submit(() -> {
                assertTrue(dispatchLocked.await(10, TimeUnit.SECONDS),
                        "Timed out waiting for real authorizeExecutorDispatch() lock");
                return recoveryWorkerService.recoverExpiredLeases(OffsetDateTime.now().plusMinutes(10));
            });

            assertTrue(dispatchLocked.await(10, TimeUnit.SECONDS), "Real authorizeExecutorDispatch() did not acquire lock in time");
            waitForPostgresBlockingRelationship(dispatchPid.get(), recoveryPid);
            allowDispatchCommit.countDown();

            var dispatchAuthResult = dispatchFuture.get(15, TimeUnit.SECONDS);
            assertTrue(dispatchAuthResult.authorized());
            int recovered = recoveryFuture.get(15, TimeUnit.SECONDS);
            assertEquals(1, recovered);
            assertTrue(dispatchPid.get() > 0 && recoveryPid.get() > 0
                            && dispatchPid.get() != recoveryPid.get(),
                    "Expected distinct transaction PostgreSQL PIDs, got dispatchPid=" + dispatchPid.get()
                            + " recoveryPid=" + recoveryPid.get());

            InfrastructureActionExecution persisted = executionRepository.findById(created.executionId()).orElseThrow();
            assertEquals(InfrastructureActionExecutionStatus.UNKNOWN, persisted.getExecutionStatus());
            assertNotNull(persisted.getExecutorDispatchedAt());
        } finally {
            dispatchLocked.countDown();
            allowDispatchCommit.countDown();
            pool.shutdownNow();
        }
    }

    @Test
    void audit_requestCancellationCancelsQueuedExecutionAndRejectsRunningOrUnknownInPostgres() {
        // 1. Request without approval requirement -> create QUEUED execution -> cancelActionRequest cancels both
        TestFixture f = createApprovedFixture();
        InfrastructureActionRequest noApprovalReq = new InfrastructureActionRequest();
        noApprovalReq.setOrganizationId(f.org().getId());
        noApprovalReq.setCloudConnectionId(f.connection().getId());
        noApprovalReq.setTargetResourceId(f.resource().getId());
        noApprovalReq.setTargetExternalResourceId(f.resource().getExternalResourceId());
        noApprovalReq.setTargetResourceType("EC2_INSTANCE");
        noApprovalReq.setActionType(InfrastructureActionType.START_EC2_INSTANCE);
        noApprovalReq.setRequestedByUserId(f.requester().getId());
        noApprovalReq.setPlanStatus(InfrastructureActionStatus.VALIDATED_DRY_RUN);
        noApprovalReq.setLifecycleStatus(InfrastructureActionLifecycleStatus.PLANNED);
        noApprovalReq.setApprovalRequired(false);
        noApprovalReq.setApprovalStatus(InfrastructureActionApprovalStatus.NOT_REQUIRED);
        noApprovalReq.setMinimumExecutorRole(OrganizationRole.ADMIN);
        noApprovalReq.setExpiresAt(OffsetDateTime.now().plusHours(6));
        noApprovalReq.setSummary("No-approval test");
        noApprovalReq = actionRequestRepository.save(noApprovalReq);

        InfrastructureActionExecutionSnapshot snap = InfrastructureActionExecutionSnapshot.fromPersistedRequest(
                noApprovalReq,
                actionRegistry.getDescriptor(InfrastructureActionType.START_EC2_INSTANCE),
                parameterSanitizer,
                f.connection(),
                OffsetDateTime.now()
        );
        var queued = persistenceService.createQueuedExecution(
                f.approver().getId(), snap, f.connection(), "pg-cancel-queued");

        actionRequestService.cancelActionRequest(
                f.approver().getId(), f.org().getId(), f.connection().getId(), noApprovalReq.getId());

        InfrastructureActionExecution cancelledExec = executionRepository.findById(queued.executionId()).orElseThrow();
        assertEquals(InfrastructureActionExecutionStatus.CANCELLED, cancelledExec.getExecutionStatus());
        InfrastructureActionRequest cancelledReq = actionRequestRepository.findById(noApprovalReq.getId()).orElseThrow();
        assertEquals(InfrastructureActionLifecycleStatus.CANCELLED, cancelledReq.getLifecycleStatus());

        // 2. If execution is RUNNING, cancelActionRequest must fail with 409 CONFLICT
        InfrastructureActionRequest runningReq = new InfrastructureActionRequest();
        runningReq.setOrganizationId(f.org().getId());
        runningReq.setCloudConnectionId(f.connection().getId());
        runningReq.setTargetResourceId(f.resource().getId());
        runningReq.setTargetExternalResourceId(f.resource().getExternalResourceId());
        runningReq.setTargetResourceType("EC2_INSTANCE");
        runningReq.setActionType(InfrastructureActionType.START_EC2_INSTANCE);
        runningReq.setRequestedByUserId(f.requester().getId());
        runningReq.setPlanStatus(InfrastructureActionStatus.VALIDATED_DRY_RUN);
        runningReq.setLifecycleStatus(InfrastructureActionLifecycleStatus.PLANNED);
        runningReq.setApprovalRequired(false);
        runningReq.setApprovalStatus(InfrastructureActionApprovalStatus.NOT_REQUIRED);
        runningReq.setMinimumExecutorRole(OrganizationRole.ADMIN);
        runningReq.setExpiresAt(OffsetDateTime.now().plusHours(6));
        runningReq.setSummary("Running block test");
        runningReq = actionRequestRepository.save(runningReq);

        InfrastructureActionExecutionSnapshot runningSnap = InfrastructureActionExecutionSnapshot.fromPersistedRequest(
                runningReq,
                actionRegistry.getDescriptor(InfrastructureActionType.START_EC2_INSTANCE),
                parameterSanitizer,
                f.connection(),
                OffsetDateTime.now()
        );
        var runningExec = persistenceService.createQueuedExecution(
                f.approver().getId(), runningSnap, f.connection(), "pg-cancel-running");
        persistenceService.claimQueuedExecution(
                f.org().getId(), f.connection().getId(), runningExec.executionId(),
                "w-cancel", OffsetDateTime.now().plusMinutes(5));

        UUID runningReqId = runningReq.getId();
        ResponseStatusException conflict = assertThrows(ResponseStatusException.class, () ->
                actionRequestService.cancelActionRequest(
                        f.approver().getId(), f.org().getId(), f.connection().getId(), runningReqId));
        assertEquals(HttpStatus.CONFLICT, conflict.getStatusCode());
    }

    @Test
    void audit_concurrentReconciliationAttempts_onlyOneTransitionsAndDeduplicatesInPostgres() throws Exception {
        TestFixture f = createApprovedFixture();
        var created = persistenceService.createQueuedExecution(
                f.approver().getId(), f.snapshot(), f.connection(), "pg-conc-reconcile");
        persistenceService.claimQueuedExecution(
                f.org().getId(), f.connection().getId(), created.executionId(),
                "w-reconcile", OffsetDateTime.now().plusMinutes(5));
        persistenceService.recordExecutionOutcome(
                f.org().getId(), f.connection().getId(), created.executionId(),
                new InfrastructureActionExecutionResult(
                        InfrastructureActionExecutionStatus.UNKNOWN,
                        "UNCERTAIN",
                        "TIMEOUT",
                        "Post-dispatch timeout",
                        Map.of()
                )
        );

        AwsExecutionCredentialProvider credProvider = mock(AwsExecutionCredentialProvider.class);
        when(credProvider.assumeExecutionCredentials(any(), any()))
                .thenReturn(new AwsExecutionCredentialProvider.ExecutionCredentials(
                        AwsSessionCredentials.create("ASIAKEY", "SECRET", "TOKEN"),
                        "arn:aws:iam::123456789012:role/InfraXenExecutionRole",
                        "arn:aws:sts::123456789012:assumed-role/InfraXenExecutionRole/session",
                        f.connection().getAccountId()));

        Ec2Client ec2 = mock(Ec2Client.class);
        when(ec2.describeInstances(any(DescribeInstancesRequest.class))).thenReturn(
                DescribeInstancesResponse.builder()
                        .reservations(Reservation.builder()
                                .ownerId(f.connection().getAccountId())
                                .instances(Instance.builder()
                                        .instanceId(f.resource().getExternalResourceId())
                                        .state(InstanceState.builder().name(InstanceStateName.RUNNING).build())
                                        .build())
                                .build())
                        .build()
        );
        Ec2ClientBuilder builder = mock(Ec2ClientBuilder.class);
        when(builder.region(any())).thenReturn(builder);
        when(builder.credentialsProvider(any())).thenReturn(builder);
        when(builder.overrideConfiguration(any(ClientOverrideConfiguration.class))).thenReturn(builder);
        when(builder.build()).thenReturn(ec2);

        AwsExecutionOutcomeVerifier verifier = new AwsExecutionOutcomeVerifier(
                credProvider, new AwsActionExecutionProperties());
        ActionExecutionReconciliationService testReconciliationService = new ActionExecutionReconciliationService(
                authorizationService,
                executionRepository,
                actionRequestRepository,
                cloudConnectionRepository,
                auditEventRepository,
                new InfrastructureActionExecutionLifecyclePolicy(),
                parameterSanitizer,
                auditService,
                verifier,
                transactionManager
        );

        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch go = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<String> r1 = pool.submit(() -> {
                try (MockedStatic<Ec2Client> ec2Static = mockStatic(Ec2Client.class)) {
                    ec2Static.when(Ec2Client::builder).thenReturn(builder);
                    ready.countDown();
                    assertTrue(go.await(5, TimeUnit.SECONDS));
                    try {
                        var resp = testReconciliationService.reconcileUnknownExecutionWithAwsVerification(
                                f.approver().getId(), f.org().getId(), f.connection().getId(), created.executionId());
                        return resp.executionStatus().name();
                    } catch (ResponseStatusException ex) {
                        return ex.getStatusCode() == HttpStatus.CONFLICT ? "CONFLICT" : "ERROR:" + ex.getStatusCode();
                    }
                }
            });
            Future<String> r2 = pool.submit(() -> {
                try (MockedStatic<Ec2Client> ec2Static = mockStatic(Ec2Client.class)) {
                    ec2Static.when(Ec2Client::builder).thenReturn(builder);
                    ready.countDown();
                    assertTrue(go.await(5, TimeUnit.SECONDS));
                    try {
                        var resp = testReconciliationService.reconcileUnknownExecutionWithAwsVerification(
                                f.approver().getId(), f.org().getId(), f.connection().getId(), created.executionId());
                        return resp.executionStatus().name();
                    } catch (ResponseStatusException ex) {
                        return ex.getStatusCode() == HttpStatus.CONFLICT ? "CONFLICT" : "ERROR:" + ex.getStatusCode();
                    }
                }
            });

            assertTrue(ready.await(5, TimeUnit.SECONDS));
            go.countDown();
            List<String> outcomes = List.of(r1.get(15, TimeUnit.SECONDS), r2.get(15, TimeUnit.SECONDS));
            assertTrue(outcomes.contains("SUCCEEDED"), "Expected one SUCCEEDED outcome, got " + outcomes);
            assertTrue(outcomes.contains("CONFLICT"), "Expected one 409 CONFLICT outcome, got " + outcomes);

            var finalExec = executionRepository.findById(created.executionId()).orElseThrow();
            assertEquals(InfrastructureActionExecutionStatus.SUCCEEDED, finalExec.getExecutionStatus());

            var auditPage = testReconciliationService.getExecutionAuditEvents(
                    f.approver().getId(), f.org().getId(), f.connection().getId(), created.executionId(), 0, 20);
            long completedEvents = auditPage.content().stream()
                    .filter(e -> "EXECUTION_RECONCILIATION_COMPLETED".equals(e.eventType().name()))
                    .count();
            assertEquals(1, completedEvents);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void audit_liveRabbitMqOutboxPublishDuplicateSafetyAndDlqRouting() throws Exception {
        TestFixture f = createApprovedFixture();
        var created = persistenceService.createQueuedExecution(
                f.approver().getId(), f.snapshot(), f.connection(), "pg-rmq-live-1");

        // 1. Publish poison malformed payload to EXECUTION_EXCHANGE -> routed to EXECUTION_DLQ via DLX
        String poisonPayload = "{invalid-poison-json-" + UUID.randomUUID();
        rabbitTemplate.convertAndSend(
                ActionExecutionRabbitConfig.EXECUTION_EXCHANGE,
                ActionExecutionRabbitConfig.EXECUTION_ROUTING_KEY,
                poisonPayload
        );

        Message dlqMsg = null;
        long dlqDeadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (System.nanoTime() < dlqDeadline) {
            dlqMsg = rabbitTemplate.receive(ActionExecutionRabbitConfig.EXECUTION_DLQ, 500);
            if (dlqMsg != null) {
                String body = new String(dlqMsg.getBody(), StandardCharsets.UTF_8);
                if (poisonPayload.equals(body)) {
                    break;
                }
            }
        }
        assertNotNull(dlqMsg, "Expected malformed poison message to be routed to EXECUTION_DLQ");
        assertEquals(poisonPayload, new String(dlqMsg.getBody(), StandardCharsets.UTF_8));

        // 2. Outbox dispatch to live RabbitMQ sets PUBLISHED in PostgreSQL and ignores duplicate dispatch
        boolean published = dispatchService.dispatchPendingExecution(
                f.org().getId(), f.connection().getId(), created.executionId());
        assertTrue(published);
        assertEquals(false, dispatchService.dispatchPendingExecution(
                f.org().getId(), f.connection().getId(), created.executionId()));

        // Wait briefly for live @RabbitListener to consume and fail-closed (because execution.enabled=false)
        long workerDeadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        InfrastructureActionExecution afterWorker = null;
        while (System.nanoTime() < workerDeadline) {
            afterWorker = executionRepository.findById(created.executionId()).orElseThrow();
            if (afterWorker.getExecutionStatus() == InfrastructureActionExecutionStatus.FAILED) {
                break;
            }
            Thread.sleep(50);
        }
        assertNotNull(afterWorker);
        assertEquals(InfrastructureActionExecutionStatus.FAILED, afterWorker.getExecutionStatus());
        assertEquals("EXECUTION_DISABLED", afterWorker.getFailureCode());
    }

    @Test
    void audit_dispatchPendingOutboxBatchCommitsEachCandidateIndependentlyInPostgres() {
        TestFixture f1 = createApprovedFixture();
        TestFixture f2 = createApprovedFixture();
        var exec1 = persistenceService.createQueuedExecution(
                f1.approver().getId(), f1.snapshot(), f1.connection(), "pg-batch-1");
        var exec2 = persistenceService.createQueuedExecution(
                f2.approver().getId(), f2.snapshot(), f2.connection(), "pg-batch-2");

        RabbitTemplate mockRabbit = mock(RabbitTemplate.class);
        AtomicInteger publishInvocation = new AtomicInteger();
        org.mockito.Mockito.doAnswer(inv -> {
            if (publishInvocation.incrementAndGet() == 1) {
                CorrelationData cd = inv.getArgument(4);
                cd.getFuture().complete(new CorrelationData.Confirm(true, null));
                return null;
            }
            throw new RuntimeException("broker down on second item");
        }).when(mockRabbit).convertAndSend(
                any(String.class),
                any(String.class),
                any(Object.class),
                any(org.springframework.amqp.core.MessagePostProcessor.class),
                any(CorrelationData.class));

        ActionExecutionAuditService failingSecondAudit = mock(ActionExecutionAuditService.class);
        org.mockito.Mockito.doAnswer(inv -> {
            UUID eventExecId = inv.getArgument(2);
            if (exec2.executionId().equals(eventExecId)) {
                throw new IllegalStateException("simulated DB failure on candidate #2");
            }
            return auditService.recordExecutionEvent(
                    inv.getArgument(0), inv.getArgument(1), inv.getArgument(2),
                    inv.getArgument(3), inv.getArgument(4), inv.getArgument(5),
                    inv.getArgument(6), inv.getArgument(7), inv.getArgument(8), inv.getArgument(9));
        }).when(failingSecondAudit).recordExecutionEvent(any(), any(), any(), any(), any(), any(), any(), any(), any(), any());

        ActionExecutionDispatchService batchDispatchService = new ActionExecutionDispatchService(
                executionRepository,
                mockRabbit,
                new tools.jackson.databind.json.JsonMapper(),
                failingSecondAudit,
                transactionManager
        );

        int published = batchDispatchService.dispatchPendingOutboxBatch(10);
        assertEquals(1, published, "Candidate #1 succeeds while candidate #2 failure is isolated");

        InfrastructureActionExecution persisted1 = executionRepository.findById(exec1.executionId()).orElseThrow();
        InfrastructureActionExecution persisted2 = executionRepository.findById(exec2.executionId()).orElseThrow();
        assertEquals("PUBLISHED", persisted1.getDispatchStatus(),
                "Candidate #1 must stay committed PUBLISHED despite candidate #2 rollback");
        assertEquals("PENDING", persisted2.getDispatchStatus(),
                "Candidate #2 rollback must not roll back candidate #1");
    }

    @Test
    void audit_configDefaultsFailClosedAndHideSensitiveOperationalDetails() {
        assertEquals(false, executionProperties.isExecutionEnabled());
        assertTrue(executionProperties.getAllowedActionTypes().isEmpty());
        assertEquals(false, recoveryProperties.isOutboxSchedulerEnabled());
        assertEquals(false, recoveryProperties.isLeaseSchedulerEnabled());
        assertEquals("false", environment.getProperty("spring.jpa.show-sql"));
        assertEquals("when_authorized", environment.getProperty("management.endpoint.health.show-details"));
        assertEquals("true", environment.getProperty("spring.rabbitmq.template.mandatory"));
        assertEquals("EXPLICIT_KEYS", environment.getProperty("infraxen.actions.execution.aws.bootstrap-credential-mode"));
    }

    @Test
    void audit_unconfirmedLostAckStillSafeUnderDuplicatePublicationAndRedelivery() {
        TestFixture f = createApprovedFixture();
        var created = persistenceService.createQueuedExecution(
                f.approver().getId(), f.snapshot(), f.connection(), "pg-lost-confirm-dup");

        // Simulate publisher timeout (lost confirm after broker actually delivered message M1)
        RabbitTemplate timeoutRabbit = mock(RabbitTemplate.class);
        ActionExecutionDispatchService dispatchWithLostConfirm = new ActionExecutionDispatchService(
                executionRepository,
                timeoutRabbit,
                new tools.jackson.databind.json.JsonMapper(),
                auditService,
                transactionManager,
                java.time.Duration.ofMillis(40)
        );
        assertEquals(false, dispatchWithLostConfirm.dispatchPendingExecution(
                f.org().getId(), f.connection().getId(), created.executionId()));
        InfrastructureActionExecution afterTimeout = executionRepository.findById(created.executionId()).orElseThrow();
        assertEquals("FAILED", afterTimeout.getDispatchStatus());
        assertEquals("CONFIRMATION_TIMEOUT", afterTimeout.getLastDispatchError());

        // M1 reaches worker while duplicate M2 also arrives: DB claim + dispatch auth allow at most one execution
        AtomicInteger invocations = new AtomicInteger();
        ActionExecutionWorkerService enabledWorker = buildEnabledTestWorkerService(invocations, transactionManager);
        ActionExecutionJobMessage msg = ActionExecutionJobMessage.of(
                created.executionId(), f.org().getId(), f.connection().getId());

        assertEquals(ProcessingOutcome.EXECUTED, enabledWorker.processExecutionMessage(msg, "worker-m1"));
        assertEquals(ProcessingOutcome.DUPLICATE_IGNORED, enabledWorker.processExecutionMessage(msg, "worker-m2"));
        assertEquals(1, invocations.get());

        // Subsequent outbox recovery sees execution is already SUCCEEDED and does not re-publish
        InfrastructureActionExecution afterWorker = executionRepository.findById(created.executionId()).orElseThrow();
        assertEquals(InfrastructureActionExecutionStatus.SUCCEEDED, afterWorker.getExecutionStatus());
        afterWorker.setNextDispatchAttemptAt(OffsetDateTime.now().minusSeconds(10));
        executionRepository.save(afterWorker);
        assertEquals(false, dispatchService.dispatchPendingExecution(
                f.org().getId(), f.connection().getId(), created.executionId()));
        assertEquals(InfrastructureActionExecutionStatus.SUCCEEDED,
                executionRepository.findById(created.executionId()).orElseThrow().getExecutionStatus());
    }

    @Test
    void triggerExecutionConcurrentDifferentKeys_serializesWithPostgresLockAndAllowsOnlyOneExecution()
            throws Exception {
        TestFixture f = createApprovedFixture();
        ActionExecutionDispatchService dispatchBoundary = mock(ActionExecutionDispatchService.class);
        when(dispatchBoundary.dispatchPendingExecution(any(), any(), any())).thenReturn(true);

        InfrastructureActionExecutionOrchestrationServiceImpl orchestrationService =
                buildEnabledTestOrchestrationService(dispatchBoundary, persistenceService);

        ExecutorService pool = Executors.newFixedThreadPool(2);
        CyclicBarrier barrier = new CyclicBarrier(2);
        try {
            Future<Object> f1 = pool.submit(() -> {
                barrier.await(10, TimeUnit.SECONDS);
                try {
                    return orchestrationService.triggerExecution(
                            f.approver().getId(),
                            f.org().getId(),
                            f.request().getId(),
                            "idem-pg-concurrent-a-" + UUID.randomUUID(),
                            new InfrastructureActionExecutionRequest(
                                    true, f.resource().getExternalResourceId(), "concurrent-a")
                    );
                } catch (ResponseStatusException ex) {
                    return ex;
                }
            });

            Future<Object> f2 = pool.submit(() -> {
                barrier.await(10, TimeUnit.SECONDS);
                try {
                    return orchestrationService.triggerExecution(
                            f.approver().getId(),
                            f.org().getId(),
                            f.request().getId(),
                            "idem-pg-concurrent-b-" + UUID.randomUUID(),
                            new InfrastructureActionExecutionRequest(
                                    true, f.resource().getExternalResourceId(), "concurrent-b")
                    );
                } catch (ResponseStatusException ex) {
                    return ex;
                }
            });

            Object r1 = f1.get(15, TimeUnit.SECONDS);
            Object r2 = f2.get(15, TimeUnit.SECONDS);

            List<InfrastructureActionExecutionResponse> successes = new ArrayList<>();
            List<ResponseStatusException> conflicts = new ArrayList<>();
            for (Object r : List.of(r1, r2)) {
                if (r instanceof InfrastructureActionExecutionResponse resp) {
                    successes.add(resp);
                } else if (r instanceof ResponseStatusException ex) {
                    conflicts.add(ex);
                }
            }

            assertEquals(1, successes.size(), "Exactly one concurrent request with different keys should succeed");
            assertEquals(1, conflicts.size(), "Competing concurrent request should fail with 409 CONFLICT");
            assertEquals(HttpStatus.CONFLICT, conflicts.get(0).getStatusCode());
            assertEquals(InfrastructureActionExecutionStatus.QUEUED, successes.get(0).executionStatus());

            Integer rowCount = jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM infrastructure_action_executions WHERE action_request_id = ?",
                    Integer.class,
                    f.request().getId());
            assertEquals(1, rowCount);

            verify(dispatchBoundary, times(1)).dispatchPendingExecution(
                    f.org().getId(), f.connection().getId(), successes.get(0).executionId());
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void triggerExecutionConcurrentSameKey_replaysSingleExecutionWithoutDuplicates() throws Exception {
        TestFixture f = createApprovedFixture();
        ActionExecutionDispatchService dispatchBoundary = mock(ActionExecutionDispatchService.class);
        when(dispatchBoundary.dispatchPendingExecution(any(), any(), any())).thenReturn(true);

        InfrastructureActionExecutionOrchestrationServiceImpl orchestrationService =
                buildEnabledTestOrchestrationService(dispatchBoundary, persistenceService);

        String sharedIdempotencyKey = "idem-pg-same-" + UUID.randomUUID();
        ExecutorService pool = Executors.newFixedThreadPool(2);
        CyclicBarrier barrier = new CyclicBarrier(2);
        try {
            Future<InfrastructureActionExecutionResponse> f1 = pool.submit(() -> {
                barrier.await(10, TimeUnit.SECONDS);
                return orchestrationService.triggerExecution(
                        f.approver().getId(),
                        f.org().getId(),
                        f.request().getId(),
                        sharedIdempotencyKey,
                        new InfrastructureActionExecutionRequest(
                                true, f.resource().getExternalResourceId(), "replay-1")
                );
            });

            Future<InfrastructureActionExecutionResponse> f2 = pool.submit(() -> {
                barrier.await(10, TimeUnit.SECONDS);
                return orchestrationService.triggerExecution(
                        f.approver().getId(),
                        f.org().getId(),
                        f.request().getId(),
                        sharedIdempotencyKey,
                        new InfrastructureActionExecutionRequest(
                                true, f.resource().getExternalResourceId(), "replay-2")
                );
            });

            InfrastructureActionExecutionResponse r1 = f1.get(15, TimeUnit.SECONDS);
            InfrastructureActionExecutionResponse r2 = f2.get(15, TimeUnit.SECONDS);

            assertNotNull(r1.executionId());
            assertEquals(r1.executionId(), r2.executionId());
            assertEquals(InfrastructureActionExecutionStatus.QUEUED, r1.executionStatus());
            assertEquals(InfrastructureActionExecutionStatus.QUEUED, r2.executionStatus());

            Integer rowCount = jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM infrastructure_action_executions WHERE action_request_id = ?",
                    Integer.class,
                    f.request().getId());
            assertEquals(1, rowCount);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void triggerExecution_commitsQueuedExecutionBeforeInvokingDispatch() {
        TestFixture f = createApprovedFixture();
        AtomicInteger dispatchCalls = new AtomicInteger();
        AtomicInteger visibleInIndependentTxCount = new AtomicInteger();

        TransactionTemplate independentReadTx = new TransactionTemplate(transactionManager);
        independentReadTx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        independentReadTx.setReadOnly(true);

        ActionExecutionDispatchService verifyingDispatch = mock(ActionExecutionDispatchService.class);
        when(verifyingDispatch.dispatchPendingExecution(any(), any(), any())).thenAnswer(invocation -> {
            dispatchCalls.incrementAndGet();
            UUID orgId = invocation.getArgument(0);
            UUID executionId = invocation.getArgument(2);

            Boolean committedAndVisible = independentReadTx.execute(status -> {
                InfrastructureActionExecution exec = executionRepository
                        .findByIdAndOrganizationId(executionId, orgId)
                        .orElse(null);
                return exec != null
                        && exec.getExecutionStatus() == InfrastructureActionExecutionStatus.QUEUED;
            });
            if (Boolean.TRUE.equals(committedAndVisible)) {
                visibleInIndependentTxCount.incrementAndGet();
            }
            return true;
        });

        InfrastructureActionExecutionOrchestrationServiceImpl orchestrationService =
                buildEnabledTestOrchestrationService(verifyingDispatch, persistenceService);

        InfrastructureActionExecutionResponse response = orchestrationService.triggerExecution(
                f.approver().getId(),
                f.org().getId(),
                f.request().getId(),
                "idem-pg-commit-before-dispatch-" + UUID.randomUUID(),
                new InfrastructureActionExecutionRequest(
                        true, f.resource().getExternalResourceId(), "verify commit boundary")
        );

        assertEquals(InfrastructureActionExecutionStatus.QUEUED, response.executionStatus());
        assertEquals(1, dispatchCalls.get());
        assertEquals(1, visibleInIndependentTxCount.get(),
                "Queued execution must already be committed and visible to an independent transaction when dispatch runs");
    }

    @Test
    void triggerExecution_rollbackOnFailurePreventsDispatchAndLeavesNoRows() {
        TestFixture f = createApprovedFixture();
        ActionExecutionDispatchService dispatchBoundary = mock(ActionExecutionDispatchService.class);

        InfrastructureActionExecutionPersistenceService failingAfterInsertPersistence =
                new InfrastructureActionExecutionPersistenceService() {
                    @Override
                    public InfrastructureActionExecutionResponse createQueuedExecution(
                            UUID actorUserId,
                            InfrastructureActionExecutionSnapshot snapshot,
                            CloudConnection connection,
                            String idempotencyKey) {
                        persistenceService.createQueuedExecution(actorUserId, snapshot, connection, idempotencyKey);
                        throw new IllegalStateException("Simulated test failure before TX 1 commit");
                    }

                    @Override
                    public InfrastructureActionExecutionResponse claimQueuedExecution(
                            UUID organizationId, UUID cloudConnectionId, UUID executionId,
                            String workerId, OffsetDateTime leaseExpiresAt) {
                        return persistenceService.claimQueuedExecution(
                                organizationId, cloudConnectionId, executionId, workerId, leaseExpiresAt);
                    }

                    @Override
                    public InfrastructureActionExecutionResponse recordExecutionOutcome(
                            UUID organizationId, UUID cloudConnectionId, UUID executionId,
                            InfrastructureActionExecutionResult result) {
                        return persistenceService.recordExecutionOutcome(
                                organizationId, cloudConnectionId, executionId, result);
                    }

                    @Override
                    public InfrastructureActionExecutionResponse cancelQueuedExecution(
                            UUID actorUserId, UUID organizationId, UUID cloudConnectionId,
                            UUID executionId, String reason) {
                        return persistenceService.cancelQueuedExecution(
                                actorUserId, organizationId, cloudConnectionId, executionId, reason);
                    }

                    @Override
                    public InfrastructureActionExecutionResponse getExecution(
                            UUID organizationId, UUID cloudConnectionId, UUID executionId) {
                        return persistenceService.getExecution(organizationId, cloudConnectionId, executionId);
                    }
                };

        InfrastructureActionExecutionOrchestrationServiceImpl orchestrationService =
                buildEnabledTestOrchestrationService(dispatchBoundary, failingAfterInsertPersistence);

        assertThrows(IllegalStateException.class, () -> orchestrationService.triggerExecution(
                f.approver().getId(),
                f.org().getId(),
                f.request().getId(),
                "idem-pg-rollback-" + UUID.randomUUID(),
                new InfrastructureActionExecutionRequest(
                        true, f.resource().getExternalResourceId(), "verify rollback")
        ));

        verifyNoInteractions(dispatchBoundary);

        Integer execCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM infrastructure_action_executions WHERE action_request_id = ?",
                Integer.class,
                f.request().getId());
        assertEquals(0, execCount, "Rolled-back execution must not persist");

        Integer auditCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM infrastructure_action_audit_events WHERE action_request_id = ? AND event_type = 'EXECUTION_QUEUED'",
                Integer.class,
                f.request().getId());
        assertEquals(0, auditCount, "Rolled-back execution audit event must not persist");
    }

    @Test
    void recordExecutionEvent_duplicateDedupKey_doesNotAbortPostgreSqlTransaction() {
        TestFixture f = createApprovedFixture();
        var created = persistenceService.createQueuedExecution(
                f.approver().getId(), f.snapshot(), f.connection(), "pg-audit-dedup-tx");

        TransactionTemplate txTemplate = new TransactionTemplate(transactionManager);
        txTemplate.executeWithoutResult(status -> {
            boolean first = auditService.recordExecutionEvent(
                    f.org().getId(),
                    f.request().getId(),
                    created.executionId(),
                    null,
                    "SYSTEM_WORKER",
                    com.infraxen.cloud.actions.InfrastructureActionAuditEventType.EXECUTION_STARTED,
                    "QUEUED",
                    "RUNNING",
                    Map.of("attemptCount", 1),
                    "pg-dedup-tx-safe"
            );
            assertTrue(first, "First audit insert must succeed");

            // Simulate a concurrent race that reaches the DB INSERT directly with the same dedup_key.
            int duplicateInserted = auditEventRepository.insertForOrganizationIdIgnoreDuplicate(
                    UUID.randomUUID(),
                    f.org().getId(),
                    f.request().getId(),
                    created.executionId(),
                    "pg-dedup-tx-safe",
                    null,
                    "EXECUTION_STARTED",
                    "QUEUED",
                    "RUNNING",
                    "{\"attemptCount\":1}",
                    OffsetDateTime.now()
            );
            assertEquals(0, duplicateInserted, "Duplicate dedup_key must be ignored by ON CONFLICT DO NOTHING");

            // Subsequent query in the SAME transaction must succeed (PostgreSQL transaction not aborted).
            Integer countInSameTx = jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM infrastructure_action_audit_events WHERE organization_id = ? AND dedup_key = ?",
                    Integer.class,
                    f.org().getId(),
                    "pg-dedup-tx-safe"
            );
            assertEquals(1, countInSameTx);
        });

        Integer committedCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM infrastructure_action_audit_events WHERE organization_id = ? AND dedup_key = ?",
                Integer.class,
                f.org().getId(),
                "pg-dedup-tx-safe"
        );
        assertEquals(1, committedCount);
    }

    @Test
    void createQueuedExecution_concurrentSameIdempotencyKeyAcrossDifferentRequests_conflictsWithoutPgAbort()
            throws Exception {
        TestFixture f = createApprovedFixture();

        InfrastructureActionRequest req2 = new InfrastructureActionRequest();
        req2.setOrganizationId(f.org().getId());
        req2.setCloudConnectionId(f.connection().getId());
        req2.setTargetResourceId(f.resource().getId());
        req2.setTargetExternalResourceId(f.resource().getExternalResourceId());
        req2.setTargetResourceType("EC2_INSTANCE");
        req2.setActionType(InfrastructureActionType.START_EC2_INSTANCE);
        req2.setRequestedByUserId(f.requester().getId());
        req2.setPlanStatus(InfrastructureActionStatus.VALIDATED_DRY_RUN);
        req2.setLifecycleStatus(InfrastructureActionLifecycleStatus.PLANNED);
        req2.setApprovalRequired(true);
        req2.setApprovalStatus(InfrastructureActionApprovalStatus.APPROVED);
        req2.setMinimumApproverRole(OrganizationRole.ADMIN);
        req2.setMinimumExecutorRole(OrganizationRole.ADMIN);
        req2.setDecidedByUserId(f.approver().getId());
        req2.setDecidedAt(OffsetDateTime.now().minusMinutes(1));
        req2.setExpiresAt(OffsetDateTime.now().plusHours(12));
        req2.setSummary("Start EC2 second request");
        req2 = actionRequestRepository.save(req2);

        InfrastructureActionExecutionSnapshot snapshot2 = InfrastructureActionExecutionSnapshot.fromPersistedRequest(
                req2,
                actionRegistry.getDescriptor(InfrastructureActionType.START_EC2_INSTANCE),
                parameterSanitizer,
                f.connection(),
                OffsetDateTime.now()
        );

        String sharedKey = "pg-concurrent-cross-req-idem";
        CyclicBarrier barrier = new CyclicBarrier(2);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<Object> f1Result = pool.submit(() -> {
                barrier.await(5, TimeUnit.SECONDS);
                try {
                    return persistenceService.createQueuedExecution(
                            f.approver().getId(), f.snapshot(), f.connection(), sharedKey);
                } catch (Exception ex) {
                    return ex;
                }
            });
            Future<Object> f2Result = pool.submit(() -> {
                barrier.await(5, TimeUnit.SECONDS);
                try {
                    return persistenceService.createQueuedExecution(
                            f.approver().getId(), snapshot2, f.connection(), sharedKey);
                } catch (Exception ex) {
                    return ex;
                }
            });

            Object r1 = f1Result.get(15, TimeUnit.SECONDS);
            Object r2 = f2Result.get(15, TimeUnit.SECONDS);

            int successes = 0;
            int conflicts = 0;
            for (Object result : List.of(r1, r2)) {
                if (result instanceof InfrastructureActionExecutionResponse resp) {
                    assertEquals(InfrastructureActionExecutionStatus.QUEUED, resp.executionStatus());
                    successes++;
                } else if (result instanceof ResponseStatusException rse) {
                    assertEquals(HttpStatus.CONFLICT, rse.getStatusCode(),
                            "Expected clean 409 CONFLICT without PostgreSQL transaction abort, got: " + rse.getMessage());
                    conflicts++;
                } else {
                    org.junit.jupiter.api.Assertions.fail("Unexpected outcome: " + result);
                }
            }
            assertEquals(1, successes, "Exactly one request must win the idempotency key");
            assertEquals(1, conflicts, "Losing request must receive 409 CONFLICT");
        } finally {
            pool.shutdownNow();
        }
    }

    private InfrastructureActionExecutionOrchestrationServiceImpl buildEnabledTestOrchestrationService(
            ActionExecutionDispatchService dispatchBoundary,
            InfrastructureActionExecutionPersistenceService persistenceBoundary) {
        InfrastructureActionExecutionProperties enabledProps = new InfrastructureActionExecutionProperties();
        enabledProps.setEnabled(true);
        enabledProps.setAllowedActionTypes(Set.of(InfrastructureActionType.START_EC2_INSTANCE));
        return new InfrastructureActionExecutionOrchestrationServiceImpl(
                authorizationService,
                actionRequestRepository,
                executionRepository,
                cloudConnectionRepository,
                cloudResourceRepository,
                relationshipRepository,
                actionRegistry,
                approvalPolicy,
                enabledProps,
                parameterSanitizer,
                new InfrastructureActionFreshnessRevalidator(
                        actionRegistry,
                        approvalPolicy,
                        dryRunEngine,
                        enabledProps),
                persistenceBoundary,
                dispatchBoundary,
                reconciliationService,
                new TransactionTemplate(transactionManager)
        );
    }

    private void waitForPostgresBlockingRelationship(int holderPid, AtomicInteger waiterPidRef) throws InterruptedException {
        long deadlineNanos = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        int lastWaiterPid = 0;
        while (System.nanoTime() < deadlineNanos) {
            int waiterPid = waiterPidRef.get();
            lastWaiterPid = waiterPid;
            if (holderPid > 0 && waiterPid > 0 && holderPid != waiterPid) {
                Integer blockingCount = jdbcTemplate.queryForObject(
                        """
                        SELECT COUNT(*)
                        FROM pg_stat_activity
                        WHERE datname = current_database()
                          AND pid = ?
                          AND wait_event_type = 'Lock'
                          AND state = 'active'
                          AND ? = ANY(pg_blocking_pids(pid))
                        """,
                        Integer.class,
                        waiterPid,
                        holderPid
                );
                if (blockingCount != null && blockingCount > 0) {
                    return;
                }
            }
            Thread.sleep(20);
        }
        org.junit.jupiter.api.Assertions.fail(
                "Expected PostgreSQL session pid=" + lastWaiterPid + " to be blocked by holder pid=" + holderPid);
    }

    private ActionExecutionWorkerService buildEnabledTestWorkerService(
            AtomicInteger invocations,
            PlatformTransactionManager txManager) {
        InfrastructureActionExecutionProperties enabledProps = new InfrastructureActionExecutionProperties();
        enabledProps.setEnabled(true);
        enabledProps.setAllowedActionTypes(Set.of(InfrastructureActionType.START_EC2_INSTANCE));
        var delegate = new MockInfrastructureActionExecutor(
                InfrastructureActionType.START_EC2_INSTANCE, MockOutcomeMode.SIMULATED_SUCCESS);
        InfrastructureActionExecutor countingExecutor = new InfrastructureActionExecutor() {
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
        return new ActionExecutionWorkerService(
                executionRepository,
                actionRequestRepository,
                cloudConnectionRepository,
                cloudResourceRepository,
                relationshipRepository,
                authorizationService,
                persistenceService,
                actionRegistry,
                new ActionExecutionExecutorRegistry(List.of(countingExecutor)),
                enabledProps,
                new InfrastructureActionFreshnessRevalidator(
                        actionRegistry,
                        new InfrastructureActionApprovalPolicy(),
                        new InfrastructureActionDryRunEngine(),
                        enabledProps),
                txManager
        );
    }

    private record TestFixture(
            Organization org,
            User requester,
            User approver,
            CloudConnection connection,
            CloudResource resource,
            InfrastructureActionRequest request,
            InfrastructureActionExecutionSnapshot snapshot
    ) {
    }
}
