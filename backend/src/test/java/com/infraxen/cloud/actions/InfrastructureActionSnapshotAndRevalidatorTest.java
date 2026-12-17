package com.infraxen.cloud.actions;

import com.infraxen.cloud.entity.CloudConnection;
import com.infraxen.cloud.entity.CloudResource;
import com.infraxen.cloud.entity.InfrastructureActionRequest;
import com.infraxen.organization.entity.OrganizationRole;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.OffsetDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class InfrastructureActionSnapshotAndRevalidatorTest {

    private final InfrastructureActionRegistry registry = new InfrastructureActionRegistry();
    private final InfrastructureActionApprovalPolicy approvalPolicy = new InfrastructureActionApprovalPolicy();
    private final InfrastructureActionParameterSanitizer sanitizer = new InfrastructureActionParameterSanitizer();
    private final InfrastructureActionDryRunEngine dryRunEngine = new InfrastructureActionDryRunEngine(approvalPolicy);

    private InfrastructureActionExecutionProperties executionProperties;
    private InfrastructureActionFreshnessRevalidator revalidator;

    private UUID orgId;
    private UUID connId;
    private UUID reqId;
    private UUID resourceId;
    private UUID requesterId;
    private UUID approverId;
    private OffsetDateTime now;

    @BeforeEach
    void setUp() {
        executionProperties = new InfrastructureActionExecutionProperties();
        executionProperties.setEnabled(true);
        executionProperties.setAllowedActionTypes(Set.of(
                InfrastructureActionType.START_EC2_INSTANCE,
                InfrastructureActionType.DELETE_EBS_VOLUME,
                InfrastructureActionType.MODIFY_SECURITY_GROUP_INGRESS
        ));
        revalidator = new InfrastructureActionFreshnessRevalidator(
                registry, approvalPolicy, dryRunEngine, executionProperties);

        orgId = UUID.randomUUID();
        connId = UUID.randomUUID();
        reqId = UUID.randomUUID();
        resourceId = UUID.randomUUID();
        requesterId = UUID.randomUUID();
        approverId = UUID.randomUUID();
        now = OffsetDateTime.now();
    }

    @Test
    void snapshotCreation_defensivelyCopiesParametersAndFailsClosedWhenIncomplete() {
        Map<String, Object> sourceParams = new HashMap<>();
        sourceParams.put("ruleAction", "RESTRICT");
        sourceParams.put("cidr", "10.0.0.0/24");
        sourceParams.put("protocol", "tcp");
        sourceParams.put("portRange", "22");

        InfrastructureActionRequest sgReq = approvedRequest(
                InfrastructureActionType.MODIFY_SECURITY_GROUP_INGRESS,
                "SECURITY_GROUP",
                "sg-0123",
                OrganizationRole.ADMIN,
                sourceParams
        );
        CloudConnection conn = activeAwsConnection();

        InfrastructureActionExecutionSnapshot snapshot = InfrastructureActionExecutionSnapshot.fromPersistedRequest(
                sgReq,
                registry.getDescriptor(InfrastructureActionType.MODIFY_SECURITY_GROUP_INGRESS),
                sanitizer,
                conn,
                now
        );

        assertTrue(snapshot.matchesIntegrityDigest());
        assertEquals("10.0.0.0/24", snapshot.approvedParameters().get("cidr"));

        // Mutating original map does not affect snapshot, and snapshot map is immutable
        sourceParams.put("cidr", "0.0.0.0/0");
        assertEquals("10.0.0.0/24", snapshot.approvedParameters().get("cidr"));
        assertThrows(UnsupportedOperationException.class, () -> snapshot.approvedParameters().put("cidr", "0.0.0.0/0"));

        // Missing required SG parameter fails closed
        sgReq.setSanitizedParameters(Map.of("ruleAction", "RESTRICT"));
        assertThrows(IllegalStateException.class, () -> InfrastructureActionExecutionSnapshot.fromPersistedRequest(
                sgReq,
                registry.getDescriptor(InfrastructureActionType.MODIFY_SECURITY_GROUP_INGRESS),
                sanitizer,
                conn,
                now
        ));

        // Missing persisted approval fails closed
        InfrastructureActionRequest unapproved = approvedRequest(
                InfrastructureActionType.START_EC2_INSTANCE, "EC2_INSTANCE", "i-0123", OrganizationRole.ADMIN, Map.of());
        unapproved.setApprovalStatus(InfrastructureActionApprovalStatus.REQUIRED);
        assertThrows(IllegalStateException.class, () -> InfrastructureActionExecutionSnapshot.fromPersistedRequest(
                unapproved,
                registry.getDescriptor(InfrastructureActionType.START_EC2_INSTANCE),
                sanitizer,
                conn,
                now
        ));
    }

    @Test
    void validFreshApprovedSnapshot_isEligible() {
        InfrastructureActionRequest req = approvedRequest(
                InfrastructureActionType.START_EC2_INSTANCE, "EC2_INSTANCE", "i-0123", OrganizationRole.ADMIN, Map.of());
        CloudConnection conn = activeAwsConnection();
        CloudResource stoppedEc2 = activeResource("EC2_INSTANCE", "i-0123", Map.of("state", "stopped"));
        InfrastructureActionExecutionSnapshot snapshot = InfrastructureActionExecutionSnapshot.fromPersistedRequest(
                req,
                registry.getDescriptor(InfrastructureActionType.START_EC2_INSTANCE),
                sanitizer,
                conn,
                now
        );

        ExecutionRevalidationResult result = revalidator.revalidate(
                snapshot, req, conn, stoppedEc2, List.of(stoppedEc2), List.of(),
                approverId, OrganizationRole.ADMIN, OrganizationRole.ADMIN, true, true, now
        );

        assertTrue(result.eligible());
        assertEquals(ExecutionRevalidationStatus.ELIGIBLE, result.status());
        assertNotNull(result.revalidatedDryRunPlan());
    }

    @Test
    void revalidator_blocksDisabledFeatureTamperedSnapshotAndLifecycleIssues() {
        InfrastructureActionRequest req = approvedRequest(
                InfrastructureActionType.START_EC2_INSTANCE, "EC2_INSTANCE", "i-0123", OrganizationRole.ADMIN, Map.of());
        CloudConnection conn = activeAwsConnection();
        CloudResource stoppedEc2 = activeResource("EC2_INSTANCE", "i-0123", Map.of("state", "stopped"));
        InfrastructureActionExecutionSnapshot snapshot = InfrastructureActionExecutionSnapshot.fromPersistedRequest(
                req, registry.getDescriptor(InfrastructureActionType.START_EC2_INSTANCE), sanitizer, conn, now);

        // Disabled feature flag
        executionProperties.setEnabled(false);
        assertIneligible(ExecutionRevalidationStatus.INELIGIBLE_FEATURE_DISABLED,
                revalidator.revalidate(snapshot, req, conn, stoppedEc2, List.of(stoppedEc2), List.of(),
                        approverId, OrganizationRole.ADMIN, OrganizationRole.ADMIN, true, true, now));
        executionProperties.setEnabled(true);

        // Null or tampered snapshot (rebound org)
        assertIneligible(ExecutionRevalidationStatus.INELIGIBLE_SNAPSHOT,
                revalidator.revalidate(null, req, conn, stoppedEc2, List.of(stoppedEc2), List.of(),
                        approverId, OrganizationRole.ADMIN, OrganizationRole.ADMIN, true, true, now));

        InfrastructureActionExecutionSnapshot tampered = new InfrastructureActionExecutionSnapshot(
                snapshot.snapshotVersion(), UUID.randomUUID(), snapshot.cloudConnectionId(), snapshot.actionRequestId(),
                snapshot.actionType(), snapshot.targetResourceId(), snapshot.targetExternalResourceId(),
                snapshot.targetResourceType(), snapshot.approvedParameters(), snapshot.requestedByUserId(),
                snapshot.approvedByUserId(), snapshot.approvedAt(), snapshot.requestExpiresAt(),
                snapshot.inventorySyncedAt(), snapshot.canonicalDigest(), snapshot.snapshotCreatedAt()
        );
        assertIneligible(ExecutionRevalidationStatus.INELIGIBLE_SNAPSHOT,
                revalidator.revalidate(tampered, req, conn, stoppedEc2, List.of(stoppedEc2), List.of(),
                        approverId, OrganizationRole.ADMIN, OrganizationRole.ADMIN, true, true, now));

        // Cancelled lifecycle
        req.setLifecycleStatus(InfrastructureActionLifecycleStatus.CANCELLED);
        assertIneligible(ExecutionRevalidationStatus.INELIGIBLE_LIFECYCLE,
                revalidator.revalidate(snapshot, req, conn, stoppedEc2, List.of(stoppedEc2), List.of(),
                        approverId, OrganizationRole.ADMIN, OrganizationRole.ADMIN, true, true, now));

        // Expired request
        req.setLifecycleStatus(InfrastructureActionLifecycleStatus.PLANNED);
        req.setExpiresAt(now.minusMinutes(1));
        assertIneligible(ExecutionRevalidationStatus.INELIGIBLE_LIFECYCLE,
                revalidator.revalidate(snapshot, req, conn, stoppedEc2, List.of(stoppedEc2), List.of(),
                        approverId, OrganizationRole.ADMIN, OrganizationRole.ADMIN, true, true, now));
    }

    @Test
    void revalidator_blocksApprovalPolicyConnectionTargetInventoryAndPreconditions() {
        InfrastructureActionRequest ebsReq = approvedRequest(
                InfrastructureActionType.DELETE_EBS_VOLUME, "EBS_VOLUME", "vol-0123", OrganizationRole.OWNER, Map.of());
        CloudConnection conn = activeAwsConnection();
        CloudResource ebs = activeResource("EBS_VOLUME", "vol-0123", Map.of("state", "available"));
        InfrastructureActionExecutionSnapshot ebsSnap = InfrastructureActionExecutionSnapshot.fromPersistedRequest(
                ebsReq, registry.getDescriptor(InfrastructureActionType.DELETE_EBS_VOLUME), sanitizer, conn, now);

        // Tightened policy / insufficient deciderRole (ADMIN cannot approve OWNER-only destructive action)
        assertIneligible(ExecutionRevalidationStatus.INELIGIBLE_APPROVAL_POLICY,
                revalidator.revalidate(ebsSnap, ebsReq, conn, ebs, List.of(ebs), List.of(),
                        approverId, OrganizationRole.OWNER, OrganizationRole.ADMIN, true, true, now));

        // Unauthenticated actor fails closed
        assertIneligible(ExecutionRevalidationStatus.INELIGIBLE_APPROVAL_POLICY,
                revalidator.revalidate(ebsSnap, ebsReq, conn, ebs, List.of(ebs), List.of(),
                        approverId, OrganizationRole.OWNER, OrganizationRole.OWNER, false, true, now));

        // Inactive or non-AWS connection
        conn.setStatus("PENDING");
        assertIneligible(ExecutionRevalidationStatus.INELIGIBLE_CONNECTION,
                revalidator.revalidate(ebsSnap, ebsReq, conn, ebs, List.of(ebs), List.of(),
                        approverId, OrganizationRole.OWNER, OrganizationRole.OWNER, true, true, now));
        conn.setStatus("ACTIVE");
        conn.setProvider("AZURE");
        assertIneligible(ExecutionRevalidationStatus.INELIGIBLE_CONNECTION,
                revalidator.revalidate(ebsSnap, ebsReq, conn, ebs, List.of(ebs), List.of(),
                        approverId, OrganizationRole.OWNER, OrganizationRole.OWNER, true, true, now));
        conn.setProvider("AWS");

        // Changed external target ID or missing from inventory
        ebs.setExternalResourceId("vol-9999");
        assertIneligible(ExecutionRevalidationStatus.INELIGIBLE_TARGET,
                revalidator.revalidate(ebsSnap, ebsReq, conn, ebs, List.of(ebs), List.of(),
                        approverId, OrganizationRole.OWNER, OrganizationRole.OWNER, true, true, now));
        ebs.setExternalResourceId("vol-0123");
        assertIneligible(ExecutionRevalidationStatus.INELIGIBLE_TARGET,
                revalidator.revalidate(ebsSnap, ebsReq, conn, ebs, List.of(), List.of(),
                        approverId, OrganizationRole.OWNER, OrganizationRole.OWNER, true, true, now));

        // Stale sync (>24h) and failed sync
        conn.setLastSuccessfulSyncAt(now.minusHours(25));
        assertIneligible(ExecutionRevalidationStatus.INELIGIBLE_INVENTORY,
                revalidator.revalidate(ebsSnap, ebsReq, conn, ebs, List.of(ebs), List.of(),
                        approverId, OrganizationRole.OWNER, OrganizationRole.OWNER, true, true, now));
        conn.setLastSuccessfulSyncAt(now.minusHours(1));
        conn.setSyncStatus("FAILED");
        assertIneligible(ExecutionRevalidationStatus.INELIGIBLE_INVENTORY,
                revalidator.revalidate(ebsSnap, ebsReq, conn, ebs, List.of(ebs), List.of(),
                        approverId, OrganizationRole.OWNER, OrganizationRole.OWNER, true, true, now));
        conn.setSyncStatus("SUCCESS");

        // Action-specific precondition failure (START_EC2_INSTANCE on already running EC2)
        InfrastructureActionRequest startReq = approvedRequest(
                InfrastructureActionType.START_EC2_INSTANCE, "EC2_INSTANCE", "i-0123", OrganizationRole.ADMIN, Map.of());
        CloudResource runningEc2 = activeResource("EC2_INSTANCE", "i-0123", Map.of("state", "running"));
        InfrastructureActionExecutionSnapshot startSnap = InfrastructureActionExecutionSnapshot.fromPersistedRequest(
                startReq, registry.getDescriptor(InfrastructureActionType.START_EC2_INSTANCE), sanitizer, conn, now);
        assertIneligible(ExecutionRevalidationStatus.INELIGIBLE_PRECONDITIONS,
                revalidator.revalidate(startSnap, startReq, conn, runningEc2, List.of(runningEc2), List.of(),
                        approverId, OrganizationRole.ADMIN, OrganizationRole.ADMIN, true, true, now));
    }

    private void assertIneligible(ExecutionRevalidationStatus expected, ExecutionRevalidationResult actual) {
        assertFalse(actual.eligible());
        assertEquals(expected, actual.status());
        assertFalse(actual.failureReasons().isEmpty());
    }

    private InfrastructureActionRequest approvedRequest(
            InfrastructureActionType actionType,
            String targetType,
            String externalId,
            OrganizationRole minRole,
            Map<String, Object> params) {
        InfrastructureActionRequest req = new InfrastructureActionRequest();
        req.setId(reqId);
        req.setOrganizationId(orgId);
        req.setCloudConnectionId(connId);
        req.setTargetResourceId(resourceId);
        req.setTargetExternalResourceId(externalId);
        req.setTargetResourceType(targetType);
        req.setActionType(actionType);
        req.setRequestedByUserId(requesterId);
        req.setPlanStatus(InfrastructureActionStatus.VALIDATED_DRY_RUN);
        req.setLifecycleStatus(InfrastructureActionLifecycleStatus.PLANNED);
        req.setApprovalRequired(true);
        req.setApprovalStatus(InfrastructureActionApprovalStatus.APPROVED);
        req.setMinimumApproverRole(minRole);
        req.setMinimumExecutorRole(minRole);
        req.setDecidedByUserId(approverId);
        req.setDecidedAt(now.minusMinutes(5));
        req.setExpiresAt(now.plusHours(12));
        req.setSanitizedParameters(params);
        req.setSummary("Approved plan");
        return req;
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
        conn.setLastSuccessfulSyncAt(now.minusHours(1));
        return conn;
    }

    private CloudResource activeResource(String type, String externalId, Map<String, Object> details) {
        CloudResource res = new CloudResource();
        res.setId(resourceId);
        res.setCloudConnectionId(connId);
        res.setResourceType(type);
        res.setExternalResourceId(externalId);
        res.setResourceName("test-resource");
        res.setLifecycleStatus("ACTIVE");
        res.setDetails(details);
        return res;
    }
}
