package com.infraxen.cloud.messaging;

import com.infraxen.cloud.actions.InfrastructureActionApprovalStatus;
import com.infraxen.cloud.actions.InfrastructureActionAuditEventType;
import com.infraxen.cloud.actions.InfrastructureActionExecutionSnapshot;
import com.infraxen.cloud.actions.InfrastructureActionExecutionStatus;
import com.infraxen.cloud.actions.InfrastructureActionLifecycleStatus;
import com.infraxen.cloud.actions.InfrastructureActionParameterSanitizer;
import com.infraxen.cloud.actions.InfrastructureActionRegistry;
import com.infraxen.cloud.actions.InfrastructureActionStatus;
import com.infraxen.cloud.actions.InfrastructureActionType;
import com.infraxen.cloud.entity.CloudConnection;
import com.infraxen.cloud.entity.CloudResource;
import com.infraxen.cloud.entity.InfrastructureActionExecution;
import com.infraxen.cloud.entity.InfrastructureActionRequest;
import com.infraxen.cloud.repository.CloudConnectionRepository;
import com.infraxen.cloud.repository.CloudResourceRepository;
import com.infraxen.cloud.repository.InfrastructureActionAuditEventRepository;
import com.infraxen.cloud.repository.InfrastructureActionExecutionRepository;
import com.infraxen.cloud.repository.InfrastructureActionRequestRepository;
import com.infraxen.cloud.service.InfrastructureActionExecutionPersistenceService;
import com.infraxen.organization.entity.Organization;
import com.infraxen.organization.entity.OrganizationMembership;
import com.infraxen.organization.entity.OrganizationRole;
import com.infraxen.organization.repository.OrganizationMembershipRepository;
import com.infraxen.organization.repository.OrganizationRepository;
import com.infraxen.user.entity.User;
import com.infraxen.user.repository.UserRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

@SpringBootTest
class ActionExecutionPublisherConfirmIntegrationTest {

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
    private InfrastructureActionRequestRepository actionRequestRepository;
    @Autowired
    private InfrastructureActionExecutionRepository executionRepository;
    @Autowired
    private InfrastructureActionAuditEventRepository auditEventRepository;
    @Autowired
    private InfrastructureActionExecutionPersistenceService persistenceService;
    @Autowired
    private InfrastructureActionRegistry actionRegistry;
    @Autowired
    private InfrastructureActionParameterSanitizer parameterSanitizer;
    @Autowired
    private ActionExecutionDispatchService dispatchService;
    @Autowired
    private JdbcTemplate jdbcTemplate;

    private final List<UUID> createdOrgIds = new ArrayList<>();
    private final List<UUID> createdUserIds = new ArrayList<>();

    @AfterEach
    void cleanUp() {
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
    void liveBrokerReturnedUnroutableMessageLeavesOutboxFailedAndRecoversOnLiveAck() throws Exception {
        User requester = new User();
        requester.setName("Req Live");
        requester.setEmail("req-rmq-" + UUID.randomUUID() + "@infraxen.io");
        requester.setPasswordHash("hashed");
        requester = userRepository.save(requester);
        createdUserIds.add(requester.getId());

        User approver = new User();
        approver.setName("App Live");
        approver.setEmail("app-rmq-" + UUID.randomUUID() + "@infraxen.io");
        approver.setPasswordHash("hashed");
        approver = userRepository.save(approver);
        createdUserIds.add(approver.getId());

        Organization org = new Organization();
        org.setName("Live RMQ Org " + UUID.randomUUID());
        org.setSlug("live-rmq-" + UUID.randomUUID());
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
        conn.setConnectionName("AWS Live RMQ");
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
        res.setResourceName("live-rmq-ec2");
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
        req.setSummary("Start EC2 Live RMQ");
        req = actionRequestRepository.save(req);

        InfrastructureActionExecutionSnapshot snapshot = InfrastructureActionExecutionSnapshot.fromPersistedRequest(
                req,
                actionRegistry.getDescriptor(InfrastructureActionType.START_EC2_INSTANCE),
                parameterSanitizer,
                conn,
                OffsetDateTime.now());

        var created = persistenceService.createQueuedExecution(
                approver.getId(), snapshot, conn, "live-confirm-return-1");

        // 1. Live mandatory publish to an unroutable routing key -> RabbitMQ basic.return -> FAILED (not PUBLISHED)
        boolean unroutablePublished = dispatchService.dispatchPendingExecutionToTarget(
                org.getId(),
                conn.getId(),
                created.executionId(),
                ActionExecutionRabbitConfig.EXECUTION_EXCHANGE,
                "unroutable.audit." + UUID.randomUUID());
        assertFalse(unroutablePublished);

        InfrastructureActionExecution afterReturn = executionRepository.findById(created.executionId()).orElseThrow();
        assertEquals(InfrastructureActionExecutionStatus.QUEUED, afterReturn.getExecutionStatus());
        assertEquals("FAILED", afterReturn.getDispatchStatus());
        assertEquals(1, afterReturn.getDispatchAttemptCount());
        assertEquals("MESSAGE_RETURNED_UNROUTABLE", afterReturn.getLastDispatchError());
        assertNotNull(afterReturn.getNextDispatchAttemptAt());

        var returnAudits = auditEventRepository.findAllByOrganizationIdAndExecutionIdOrderByCreatedAtAsc(
                org.getId(), created.executionId(), PageRequest.of(0, 20)).getContent();
        assertTrue(returnAudits.stream().anyMatch(
                e -> e.getEventType() == InfrastructureActionAuditEventType.EXECUTION_DISPATCH_RETRY_SCHEDULED));

        // 2. Clear backoff and dispatch to real execution routing key -> live broker ACK -> PUBLISHED
        afterReturn.setNextDispatchAttemptAt(OffsetDateTime.now().minusSeconds(5));
        executionRepository.save(afterReturn);

        boolean ackPublished = dispatchService.dispatchPendingExecution(
                org.getId(), conn.getId(), created.executionId());
        assertTrue(ackPublished);

        InfrastructureActionExecution afterAck = executionRepository.findById(created.executionId()).orElseThrow();
        assertEquals("PUBLISHED", afterAck.getDispatchStatus());
        assertNotNull(afterAck.getDispatchedAt());

        var ackAudits = auditEventRepository.findAllByOrganizationIdAndExecutionIdOrderByCreatedAtAsc(
                org.getId(), created.executionId(), PageRequest.of(0, 20)).getContent();
        assertTrue(ackAudits.stream().anyMatch(
                e -> e.getEventType() == InfrastructureActionAuditEventType.EXECUTION_DISPATCHED));

        // Wait for live listener to safely reject while execution is disabled
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        InfrastructureActionExecution finalExec = null;
        while (System.nanoTime() < deadline) {
            finalExec = executionRepository.findById(created.executionId()).orElseThrow();
            if (finalExec.getExecutionStatus() == InfrastructureActionExecutionStatus.FAILED) {
                break;
            }
            Thread.sleep(50);
        }
        assertNotNull(finalExec);
        assertEquals(InfrastructureActionExecutionStatus.FAILED, finalExec.getExecutionStatus());
        assertEquals("EXECUTION_DISABLED", finalExec.getFailureCode());
    }
}
