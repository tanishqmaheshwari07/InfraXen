package com.infraxen.cloud.actions;

import com.infraxen.cloud.dto.InfrastructureActionDryRunRequest;
import com.infraxen.cloud.dto.InfrastructureActionPlanResponse;
import com.infraxen.cloud.dto.InfrastructureActionPlanResponse.ActionPrecondition;
import com.infraxen.cloud.entity.CloudConnection;
import com.infraxen.cloud.entity.CloudResource;
import com.infraxen.cloud.entity.CloudResourceRelationship;
import com.infraxen.cloud.remediation.AnalysisCompleteness;
import com.infraxen.cloud.remediation.ChangeImpactAnalyzer;
import com.infraxen.cloud.remediation.ImpactLevel;
import org.junit.jupiter.api.Test;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class InfrastructureActionImpactAndPreconditionTest {

    private final InfrastructureActionRegistry registry = new InfrastructureActionRegistry();
    private final InfrastructureActionDryRunEngine engine =
            new InfrastructureActionDryRunEngine(new InfrastructureActionApprovalPolicy(), new ChangeImpactAnalyzer());

    private final UUID orgId = UUID.randomUUID();
    private final UUID connId = UUID.randomUUID();
    private final OffsetDateTime now = OffsetDateTime.now();

    @Test
    void isolatedAvailableEbsVolume_producesLowCompleteImpactAndPassedPreconditions() {
        CloudConnection conn = connection("SUCCESS");
        CloudResource ebs = resource("EBS_VOLUME", "vol-iso", "orphan-vol", "ACTIVE", Map.of("state", "available"));

        InfrastructureActionPlanResponse plan = engine.buildDryRunPlan(
                orgId, conn, ebs,
                registry.getDescriptor(InfrastructureActionType.DELETE_EBS_VOLUME),
                new InfrastructureActionDryRunRequest("DELETE_EBS_VOLUME", ebs.getId(), null, Map.of()),
                List.of(ebs), List.of(), now
        );

        assertEquals(InfrastructureActionStatus.VALIDATED_DRY_RUN, plan.status());
        assertTrue(plan.dryRun());
        assertFalse(plan.executionSupported());
        assertTrue(plan.impact().impactAnalysisAvailable());
        assertTrue(plan.impact().impactAnalysisComplete());
        assertEquals(ImpactLevel.LOW, plan.impact().impactLevel());
        assertEquals(AnalysisCompleteness.COMPLETE, plan.impact().completeness());
        assertEquals(0, plan.impact().affectedResourceCount());
        assertTrue(plan.impact().affectedResources().isEmpty());

        ActionPrecondition ebsPre = precondition(plan, "EBS_VOLUME_UNATTACHED");
        assertEquals(ActionPreconditionStatus.PASSED, ebsPre.status());
        assertTrue(ebsPre.satisfied());
    }

    @Test
    void multiHopConnectedResourcesAndCrossTenantIsolation_areReportedSafely() {
        CloudConnection conn = connection("SUCCESS");
        CloudResource sg = resource("SECURITY_GROUP", "sg-1", "web-sg", "ACTIVE", Map.of());
        CloudResource ec2 = resource("EC2_INSTANCE", "i-1", "web-01", "ACTIVE", Map.of("state", "running"));
        CloudResource ebs = resource("EBS_VOLUME", "vol-1", "root-vol", "ACTIVE", Map.of("state", "in-use"));
        CloudResource foreignResource = resource("EC2_INSTANCE", "i-foreign", "foreign", "ACTIVE", Map.of("state", "running"));
        foreignResource.setCloudConnectionId(UUID.randomUUID());

        List<CloudResourceRelationship> rels = List.of(
                edge(orgId, connId, ec2.getId(), sg.getId(), "USES_SECURITY_GROUP"),
                edge(orgId, connId, ebs.getId(), ec2.getId(), "ATTACHED_TO_INSTANCE"),
                // Cross-org and cross-connection noise must be ignored
                edge(UUID.randomUUID(), connId, sg.getId(), foreignResource.getId(), "USES_SECURITY_GROUP"),
                edge(orgId, UUID.randomUUID(), sg.getId(), foreignResource.getId(), "USES_SECURITY_GROUP")
        );

        InfrastructureActionPlanResponse plan = engine.buildDryRunPlan(
                orgId, conn, sg,
                registry.getDescriptor(InfrastructureActionType.MODIFY_SECURITY_GROUP_INGRESS),
                new InfrastructureActionDryRunRequest(
                        "MODIFY_SECURITY_GROUP_INGRESS", sg.getId(), null,
                        Map.of("ruleAction", "RESTRICT", "cidr", "10.0.0.0/24", "protocol", "tcp", "portRange", "443")
                ),
                List.of(sg, ec2, ebs, foreignResource), rels, now
        );

        assertEquals(InfrastructureActionStatus.VALIDATED_DRY_RUN, plan.status());
        assertEquals(ImpactLevel.HIGH, plan.impact().impactLevel());
        assertEquals(2, plan.impact().affectedResourceCount());
        assertEquals(2, plan.impact().maxTraversalDepth());
        assertFalse(plan.impact().truncated());
        assertTrue(plan.impact().affectedResources().stream().anyMatch(r -> r.resourceId().equals(ec2.getId()) && r.distance() == 1));
        assertTrue(plan.impact().affectedResources().stream().anyMatch(r -> r.resourceId().equals(ebs.getId()) && r.distance() == 2));
        assertFalse(plan.impact().affectedResources().stream().anyMatch(r -> r.resourceId().equals(foreignResource.getId())));
        assertTrue(plan.risks().stream().anyMatch(r -> "BLAST_RADIUS".equals(r.category())));
    }

    @Test
    void resourceCapAndFailedSyncAndMissingMetadata_behaveConservatively() {
        // 105 connected EC2 instances -> capped at 100, truncated=true, PARTIAL
        CloudConnection okConn = connection("SUCCESS");
        CloudResource sg = resource("SECURITY_GROUP", "sg-cap", "cap-sg", "ACTIVE", Map.of());
        List<CloudResource> inv = new ArrayList<>();
        inv.add(sg);
        List<CloudResourceRelationship> rels = new ArrayList<>();
        for (int i = 0; i < ChangeImpactAnalyzer.MAX_AFFECTED_RESOURCES + 5; i++) {
            CloudResource ec2 = resource("EC2_INSTANCE", "i-c-" + i, "n-" + i, "ACTIVE", Map.of("state", "running"));
            inv.add(ec2);
            rels.add(edge(orgId, connId, ec2.getId(), sg.getId(), "USES_SECURITY_GROUP"));
        }

        InfrastructureActionPlanResponse capped = engine.buildDryRunPlan(
                orgId, okConn, sg,
                registry.getDescriptor(InfrastructureActionType.MODIFY_SECURITY_GROUP_INGRESS),
                new InfrastructureActionDryRunRequest(
                        "MODIFY_SECURITY_GROUP_INGRESS", sg.getId(), null,
                        Map.of("ruleAction", "RESTRICT", "cidr", "10.0.0.0/24", "protocol", "tcp", "portRange", "443")
                ),
                inv, rels, now
        );
        assertTrue(capped.impact().truncated());
        assertEquals(ChangeImpactAnalyzer.MAX_AFFECTED_RESOURCES, capped.impact().affectedResourceCount());
        assertEquals(AnalysisCompleteness.PARTIAL, capped.impact().completeness());

        // Missing EC2 metadata + FAILED sync -> UNKNOWN preconditions, PRECONDITION_FAILED, executionSupported=false
        CloudConnection failedSyncConn = connection("FAILED");
        CloudResource ec2NoState = resource("EC2_INSTANCE", "i-nostate", "nostate", "STALE", Map.of());

        InfrastructureActionPlanResponse unknownPlan = engine.buildDryRunPlan(
                orgId, failedSyncConn, ec2NoState,
                registry.getDescriptor(InfrastructureActionType.STOP_EC2_INSTANCE),
                new InfrastructureActionDryRunRequest("STOP_EC2_INSTANCE", ec2NoState.getId(), null, Map.of()),
                List.of(ec2NoState), List.of(), now
        );

        assertEquals(InfrastructureActionStatus.PRECONDITION_FAILED, unknownPlan.status());
        assertFalse(unknownPlan.executionSupported());
        assertEquals(ActionPreconditionStatus.UNKNOWN, precondition(unknownPlan, "EC2_STOPPABLE_STATE").status());
        assertEquals(ActionPreconditionStatus.FAILED, precondition(unknownPlan, "INVENTORY_SYNC_CURRENT").status());
        assertEquals(ActionPreconditionStatus.UNKNOWN, precondition(unknownPlan, "INVENTORY_NOT_DELETED").status());
        assertEquals(ImpactLevel.UNKNOWN, unknownPlan.impact().impactLevel());
        assertEquals(AnalysisCompleteness.INCOMPLETE, unknownPlan.impact().completeness());
        assertTrue(unknownPlan.warnings().stream().anyMatch(w -> w.contains("FAILED")));
        assertTrue(unknownPlan.warnings().stream().anyMatch(w -> w.contains("STALE")));
    }

    @Test
    void inventoryFreshness_blocksStaleNullFutureAndNonSuccessSyncStates() {
        CloudResource ec2 = resource("EC2_INSTANCE", "i-fresh", "web", "ACTIVE", Map.of("state", "running"));
        InfrastructureActionDescriptor stopDesc = registry.getDescriptor(InfrastructureActionType.STOP_EC2_INSTANCE);
        InfrastructureActionDryRunRequest req =
                new InfrastructureActionDryRunRequest("STOP_EC2_INSTANCE", ec2.getId(), null, Map.of());

        // 1. SUCCESS with stale timestamp (> 24h) -> UNKNOWN & blocking
        CloudConnection staleSync = connection("SUCCESS", now.minusHours(25));
        InfrastructureActionPlanResponse staleRes = engine.buildDryRunPlan(
                orgId, staleSync, ec2, stopDesc, req, List.of(ec2), List.of(), now
        );
        assertEquals(InfrastructureActionStatus.PRECONDITION_FAILED, staleRes.status());
        assertEquals(ActionPreconditionStatus.UNKNOWN, precondition(staleRes, "INVENTORY_SYNC_CURRENT").status());
        assertTrue(precondition(staleRes, "INVENTORY_SYNC_CURRENT").blocksExecution());

        // 2. SUCCESS with null timestamp -> UNKNOWN & blocking
        CloudConnection nullSync = connection("SUCCESS", null);
        InfrastructureActionPlanResponse nullRes = engine.buildDryRunPlan(
                orgId, nullSync, ec2, stopDesc, req, List.of(ec2), List.of(), now
        );
        assertEquals(InfrastructureActionStatus.PRECONDITION_FAILED, nullRes.status());
        assertEquals(ActionPreconditionStatus.UNKNOWN, precondition(nullRes, "INVENTORY_SYNC_CURRENT").status());

        // 3. SUCCESS with future timestamp -> UNKNOWN & blocking
        CloudConnection futureSync = connection("SUCCESS", now.plusMinutes(15));
        InfrastructureActionPlanResponse futureRes = engine.buildDryRunPlan(
                orgId, futureSync, ec2, stopDesc, req, List.of(ec2), List.of(), now
        );
        assertEquals(InfrastructureActionStatus.PRECONDITION_FAILED, futureRes.status());
        assertEquals(ActionPreconditionStatus.UNKNOWN, precondition(futureRes, "INVENTORY_SYNC_CURRENT").status());

        // 4. NEVER_SYNCED, QUEUED, SYNCING -> UNKNOWN & blocking
        for (String status : List.of("NEVER_SYNCED", "QUEUED", "SYNCING")) {
            CloudConnection c = connection(status, null);
            InfrastructureActionPlanResponse res = engine.buildDryRunPlan(
                    orgId, c, ec2, stopDesc, req, List.of(ec2), List.of(), now
            );
            assertEquals(InfrastructureActionStatus.PRECONDITION_FAILED, res.status(), "Expected blocking for " + status);
            assertEquals(ActionPreconditionStatus.UNKNOWN, precondition(res, "INVENTORY_SYNC_CURRENT").status());
            assertTrue(precondition(res, "INVENTORY_SYNC_CURRENT").blocksExecution());
        }
    }

    @Test
    void ebsContradictionAndIsolatedFailedSync_behaveConservatively() {
        // EBS metadata says available + empty attachments, but persisted ATTACHED_TO_INSTANCE edge exists -> FAILED & blocking
        CloudConnection okConn = connection("SUCCESS");
        CloudResource ebs = resource("EBS_VOLUME", "vol-contra", "contra-vol", "ACTIVE", Map.of("state", "available", "attachments", List.of()));
        CloudResource ec2 = resource("EC2_INSTANCE", "i-att", "att-ec2", "ACTIVE", Map.of("state", "running"));
        List<CloudResourceRelationship> rels = List.of(
                edge(orgId, connId, ebs.getId(), ec2.getId(), "ATTACHED_TO_INSTANCE")
        );

        InfrastructureActionPlanResponse contraPlan = engine.buildDryRunPlan(
                orgId, okConn, ebs,
                registry.getDescriptor(InfrastructureActionType.DELETE_EBS_VOLUME),
                new InfrastructureActionDryRunRequest("DELETE_EBS_VOLUME", ebs.getId(), null, Map.of()),
                List.of(ebs, ec2), rels, now
        );
        assertEquals(InfrastructureActionStatus.PRECONDITION_FAILED, contraPlan.status());
        ActionPrecondition ebsPre = precondition(contraPlan, "EBS_VOLUME_UNATTACHED");
        assertEquals(ActionPreconditionStatus.FAILED, ebsPre.status());
        assertTrue(ebsPre.blocksExecution());
        assertTrue(contraPlan.warnings().stream().anyMatch(w -> w.contains("disagree")));

        // Isolated EBS on FAILED sync -> impact must NOT be COMPLETE / LOW
        CloudConnection failedConn = connection("FAILED", null);
        CloudResource isolatedEbs = resource("EBS_VOLUME", "vol-fail", "fail-vol", "ACTIVE", Map.of("state", "available"));
        InfrastructureActionPlanResponse failImpactPlan = engine.buildDryRunPlan(
                orgId, failedConn, isolatedEbs,
                registry.getDescriptor(InfrastructureActionType.DELETE_EBS_VOLUME),
                new InfrastructureActionDryRunRequest("DELETE_EBS_VOLUME", isolatedEbs.getId(), null, Map.of()),
                List.of(isolatedEbs), List.of(), now
        );
        assertEquals(InfrastructureActionStatus.PRECONDITION_FAILED, failImpactPlan.status());
        assertFalse(failImpactPlan.impact().impactAnalysisComplete());
        assertEquals(AnalysisCompleteness.INCOMPLETE, failImpactPlan.impact().completeness());
        assertEquals(ImpactLevel.UNKNOWN, failImpactPlan.impact().impactLevel());
    }

    private ActionPrecondition precondition(InfrastructureActionPlanResponse plan, String code) {
        return plan.preconditions().stream()
                .filter(p -> code.equals(p.code()))
                .findFirst()
                .orElseThrow();
    }

    private CloudConnection connection(String syncStatus) {
        return connection(syncStatus, "SUCCESS".equals(syncStatus) ? now.minusMinutes(5) : null);
    }

    private CloudConnection connection(String syncStatus, OffsetDateTime lastSuccessfulSyncAt) {
        CloudConnection c = new CloudConnection();
        c.setId(connId);
        c.setOrganizationId(orgId);
        c.setConnectionName("AWS Lab");
        c.setProvider("AWS");
        c.setRegion("ap-south-1");
        c.setSyncStatus(syncStatus);
        c.setLastSuccessfulSyncAt(lastSuccessfulSyncAt);
        return c;
    }

    private CloudResource resource(
            String type, String externalId, String name, String lifecycle, Map<String, Object> details) {
        CloudResource r = new CloudResource();
        r.setId(UUID.randomUUID());
        r.setCloudConnectionId(connId);
        r.setProvider("AWS");
        r.setResourceType(type);
        r.setExternalResourceId(externalId);
        r.setResourceName(name);
        r.setRegion("ap-south-1");
        r.setLifecycleStatus(lifecycle);
        r.setDetails(details);
        return r;
    }

    private CloudResourceRelationship edge(
            UUID edgeOrgId, UUID edgeConnId, UUID src, UUID dst, String type) {
        CloudResourceRelationship rel = new CloudResourceRelationship();
        rel.setId(UUID.randomUUID());
        rel.setOrganizationId(edgeOrgId);
        rel.setCloudConnectionId(edgeConnId);
        rel.setSourceResourceId(src);
        rel.setTargetResourceId(dst);
        rel.setRelationshipType(type);
        return rel;
    }
}
