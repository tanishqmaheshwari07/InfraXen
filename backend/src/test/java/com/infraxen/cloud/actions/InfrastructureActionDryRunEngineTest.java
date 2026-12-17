package com.infraxen.cloud.actions;

import com.infraxen.cloud.dto.InfrastructureActionDryRunRequest;
import com.infraxen.cloud.dto.InfrastructureActionPlanResponse;
import com.infraxen.cloud.entity.CloudConnection;
import com.infraxen.cloud.entity.CloudResource;
import org.junit.jupiter.api.Test;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class InfrastructureActionDryRunEngineTest {

    private final InfrastructureActionRegistry registry = new InfrastructureActionRegistry();
    private final InfrastructureActionDryRunEngine engine = new InfrastructureActionDryRunEngine();

    private final UUID orgId = UUID.randomUUID();
    private final UUID connId = UUID.randomUUID();
    private final OffsetDateTime now = OffsetDateTime.now();

    @Test
    void stopEc2Instance_validatedDryRunIncludesDisruptiveWarningsAndDeterminism() {
        CloudConnection conn = connection(orgId, connId);
        CloudResource ec2 = resource(connId, "EC2_INSTANCE", "i-0123", "web-01", "ACTIVE", Map.of("state", "running"));
        InfrastructureActionDryRunRequest req = new InfrastructureActionDryRunRequest(
                "STOP_EC2_INSTANCE", ec2.getId(), "Cost optimization test", Map.of()
        );

        InfrastructureActionPlanResponse plan1 = engine.buildDryRunPlan(
                orgId, conn, ec2, registry.getDescriptor(InfrastructureActionType.STOP_EC2_INSTANCE), req, 2, now
        );
        InfrastructureActionPlanResponse plan2 = engine.buildDryRunPlan(
                orgId, conn, ec2, registry.getDescriptor(InfrastructureActionType.STOP_EC2_INSTANCE), req, 2, now
        );

        assertEquals(InfrastructureActionStatus.VALIDATED_DRY_RUN, plan1.status());
        assertTrue(plan1.dryRun());
        assertFalse(plan1.executionSupported());
        assertTrue(plan1.requiresApproval());
        assertTrue(plan1.approvalRequired());
        assertEquals(InfrastructureActionApprovalStatus.REQUIRED, plan1.approvalStatus());
        assertTrue(plan1.approvalReason().contains("disruptive"));
        assertTrue(plan1.disruptive());
        assertFalse(plan1.destructive());
        assertTrue(plan1.validationErrors().isEmpty());
        assertFalse(plan1.proposedChanges().isEmpty());
        assertTrue(plan1.warnings().stream().anyMatch(w -> w.contains("Disruptive operation")));
        assertTrue(plan1.noChangesNotice().contains("no AWS API calls"));

        // Repeated identical requests produce deterministic plan contents
        assertEquals(plan1.preconditions(), plan2.preconditions());
        assertEquals(plan1.proposedChanges(), plan2.proposedChanges());
        assertEquals(plan1.risks(), plan2.risks());
        assertEquals(plan1.warnings(), plan2.warnings());
    }

    @Test
    void ec2LifecyclePreconditions_rejectTerminatedShuttingDownAndWarnOnMissingOrUnknownStartState() {
        CloudConnection conn = connection(orgId, connId);
        for (String blocked : List.of("terminated", "shutting-down", "stopped", "stopping", "pending")) {
            CloudResource ec2 = resource(connId, "EC2_INSTANCE", "i-" + blocked, "web", "ACTIVE", Map.of("state", blocked));
            InfrastructureActionPlanResponse res = engine.buildDryRunPlan(
                    orgId, conn, ec2, registry.getDescriptor(InfrastructureActionType.STOP_EC2_INSTANCE),
                    new InfrastructureActionDryRunRequest("STOP_EC2_INSTANCE", ec2.getId(), null, Map.of()), 0, now
            );
            assertEquals(InfrastructureActionStatus.PRECONDITION_FAILED, res.status(), "Expected failure for STOP in state " + blocked);
        }

        for (String blocked : List.of("terminated", "shutting-down", "running", "pending", "stopping")) {
            CloudResource ec2 = resource(connId, "EC2_INSTANCE", "i-start-" + blocked, "web", "ACTIVE", Map.of("state", blocked));
            InfrastructureActionPlanResponse res = engine.buildDryRunPlan(
                    orgId, conn, ec2, registry.getDescriptor(InfrastructureActionType.START_EC2_INSTANCE),
                    new InfrastructureActionDryRunRequest("START_EC2_INSTANCE", ec2.getId(), null, Map.of()), 0, now
            );
            assertEquals(InfrastructureActionStatus.PRECONDITION_FAILED, res.status(), "Expected failure for START in state " + blocked);
        }

        // START with missing state and unknown state must emit uncertainty warning
        for (Map<String, Object> details : List.of(Map.<String, Object>of(), Map.<String, Object>of("state", "unknown"))) {
            CloudResource ec2 = resource(connId, "EC2_INSTANCE", "i-unknown", "web", "ACTIVE", details);
            InfrastructureActionPlanResponse res = engine.buildDryRunPlan(
                    orgId, conn, ec2, registry.getDescriptor(InfrastructureActionType.START_EC2_INSTANCE),
                    new InfrastructureActionDryRunRequest("START_EC2_INSTANCE", ec2.getId(), null, Map.of()), 0, now
            );
            assertTrue(res.dryRun());
            assertFalse(res.executionSupported());
            assertTrue(res.warnings().stream().anyMatch(w -> w.contains("could not be confirmed as 'stopped'")));
        }

        // DELETED inventory fails precondition; STALE inventory warns clearly
        CloudResource deletedEc2 = resource(connId, "EC2_INSTANCE", "i-del", "del", "DELETED", Map.of("state", "running"));
        InfrastructureActionPlanResponse delRes = engine.buildDryRunPlan(
                orgId, conn, deletedEc2, registry.getDescriptor(InfrastructureActionType.STOP_EC2_INSTANCE),
                new InfrastructureActionDryRunRequest("STOP_EC2_INSTANCE", deletedEc2.getId(), null, Map.of()), 0, now
        );
        assertEquals(InfrastructureActionStatus.PRECONDITION_FAILED, delRes.status());

        CloudResource staleEc2 = resource(connId, "EC2_INSTANCE", "i-stale", "stale", "STALE", Map.of("state", "running"));
        InfrastructureActionPlanResponse staleRes = engine.buildDryRunPlan(
                orgId, conn, staleEc2, registry.getDescriptor(InfrastructureActionType.STOP_EC2_INSTANCE),
                new InfrastructureActionDryRunRequest("STOP_EC2_INSTANCE", staleEc2.getId(), null, Map.of()), 0, now
        );
        assertTrue(staleRes.warnings().stream().anyMatch(w -> w.contains("STALE")));
    }

    @Test
    void deleteEbsVolume_rejectsAttachedDeletingAndDeletedStates() {
        CloudConnection conn = connection(orgId, connId);
        for (String blocked : List.of("in-use", "attaching", "deleting", "deleted")) {
            CloudResource vol = resource(
                    connId, "EBS_VOLUME", "vol-" + blocked, "db-data", "ACTIVE", Map.of("state", blocked)
            );
            InfrastructureActionPlanResponse plan = engine.buildDryRunPlan(
                    orgId, conn, vol, registry.getDescriptor(InfrastructureActionType.DELETE_EBS_VOLUME),
                    new InfrastructureActionDryRunRequest("DELETE_EBS_VOLUME", vol.getId(), null, Map.of()), 1, now
            );
            assertEquals(InfrastructureActionStatus.PRECONDITION_FAILED, plan.status(), "Expected failure for EBS state " + blocked);
            assertTrue(plan.destructive());
            assertTrue(plan.disruptive());
            assertTrue(plan.dryRun());
            assertFalse(plan.executionSupported());
        }

        CloudResource attachedByList = resource(
                connId, "EBS_VOLUME", "vol-att", "db-data", "ACTIVE",
                Map.of("attachments", List.of(Map.of("instanceId", "i-0123")))
        );
        InfrastructureActionPlanResponse attachedPlan = engine.buildDryRunPlan(
                orgId, conn, attachedByList, registry.getDescriptor(InfrastructureActionType.DELETE_EBS_VOLUME),
                new InfrastructureActionDryRunRequest("DELETE_EBS_VOLUME", attachedByList.getId(), null, Map.of()), 1, now
        );
        assertEquals(InfrastructureActionStatus.PRECONDITION_FAILED, attachedPlan.status());
    }

    @Test
    void modifySecurityGroupIngress_validatesCidrProtocolAndPortRangesStrictly() {
        CloudConnection conn = connection(orgId, connId);
        CloudResource sg = resource(connId, "SECURITY_GROUP", "sg-01", "edge-sg", "ACTIVE", Map.of());
        InfrastructureActionDescriptor desc = registry.getDescriptor(InfrastructureActionType.MODIFY_SECURITY_GROUP_INGRESS);

        // Valid IPv4, IPv6, protocols, single port, range, and 'all'
        for (Map<String, Object> validParams : List.of(
                Map.<String, Object>of("ruleAction", "RESTRICT", "cidr", "10.20.0.0/16", "protocol", "tcp", "portRange", "443"),
                Map.<String, Object>of("ruleAction", "REVOKE", "cidr", "2001:db8::/32", "protocol", "udp", "portRange", "1000-2000"),
                Map.<String, Object>of("ruleAction", "ALLOW", "cidr", "0.0.0.0/0", "protocol", "-1", "portRange", "all"),
                Map.<String, Object>of("ruleAction", "ALLOW", "cidr", "::/0", "protocol", "6", "portRange", "22-22"),
                Map.<String, Object>of("ruleAction", "RESTRICT", "cidr", "10.0.0.0/8", "protocol", "icmp", "portRange", "all")
        )) {
            InfrastructureActionPlanResponse res = engine.buildDryRunPlan(
                    orgId, conn, sg, desc,
                    new InfrastructureActionDryRunRequest("MODIFY_SECURITY_GROUP_INGRESS", sg.getId(), null, validParams),
                    1, now
            );
            assertEquals(InfrastructureActionStatus.VALIDATED_DRY_RUN, res.status(), "Expected valid for " + validParams);
            assertTrue(res.dryRun());
            assertFalse(res.executionSupported());
            if ("-1".equals(validParams.get("protocol"))) {
                assertTrue(res.proposedChanges().get(0).contains("all protocols and all ports"));
            }
        }

        // Invalid CIDRs, protocols, port ranges, and semantic mismatches (-1 / ICMP with port ranges) must fail validation
        for (Map<String, Object> invalidParams : List.of(
                Map.<String, Object>of("ruleAction", "ALLOW", "cidr", "not-a-cidr", "protocol", "tcp", "portRange", "22"),
                Map.<String, Object>of("ruleAction", "ALLOW", "cidr", "999.0.0.1/24", "protocol", "tcp", "portRange", "22"),
                Map.<String, Object>of("ruleAction", "ALLOW", "cidr", "10.0.0.0/33", "protocol", "tcp", "portRange", "22"),
                Map.<String, Object>of("ruleAction", "ALLOW", "cidr", "10.0.0.0/24", "protocol", "http", "portRange", "22"),
                Map.<String, Object>of("ruleAction", "ALLOW", "cidr", "10.0.0.0/24", "protocol", "256", "portRange", "22"),
                Map.<String, Object>of("ruleAction", "ALLOW", "cidr", "10.0.0.0/24", "protocol", "tcp", "portRange", "abc"),
                Map.<String, Object>of("ruleAction", "ALLOW", "cidr", "10.0.0.0/24", "protocol", "tcp", "portRange", "-22"),
                Map.<String, Object>of("ruleAction", "ALLOW", "cidr", "10.0.0.0/24", "protocol", "tcp", "portRange", "70000"),
                Map.<String, Object>of("ruleAction", "ALLOW", "cidr", "10.0.0.0/24", "protocol", "tcp", "portRange", "2000-1000"),
                Map.<String, Object>of("ruleAction", "ALLOW", "cidr", "10.0.0.0/24", "protocol", "tcp", "portRange", "22:80"),
                Map.<String, Object>of("ruleAction", "ALLOW", "cidr", "10.0.0.0/24", "protocol", "-1", "portRange", "22"),
                Map.<String, Object>of("ruleAction", "ALLOW", "cidr", "10.0.0.0/24", "protocol", "icmp", "portRange", "80-443"),
                Map.<String, Object>of("ruleAction", "ALLOW", "cidr", "10.0.0.0/24", "protocol", "1", "portRange", "80-443"),
                Map.<String, Object>of("ruleAction", "ALLOW", "cidr", "2001:db8::/32", "protocol", "58", "portRange", "80-443")
        )) {
            InfrastructureActionPlanResponse res = engine.buildDryRunPlan(
                    orgId, conn, sg, desc,
                    new InfrastructureActionDryRunRequest("MODIFY_SECURITY_GROUP_INGRESS", sg.getId(), null, invalidParams),
                    1, now
            );
            assertEquals(InfrastructureActionStatus.INVALID_REQUEST, res.status(), "Expected invalid for " + invalidParams);
            assertFalse(res.validationErrors().isEmpty());
            assertTrue(res.proposedChanges().isEmpty());
        }
    }

    @Test
    void rejectsUnknownKeysNestedAndAlternateCaseForbiddenKeysAndOversizedStructures() {
        CloudConnection conn = connection(orgId, connId);
        CloudResource ec2 = resource(connId, "EC2_INSTANCE", "i-1", "w1", "ACTIVE", Map.of("state", "running"));
        InfrastructureActionDescriptor stopDesc = registry.getDescriptor(InfrastructureActionType.STOP_EC2_INSTANCE);

        // Unknown top-level key for EC2 action
        InfrastructureActionPlanResponse unknownKey = engine.buildDryRunPlan(
                orgId, conn, ec2, stopDesc,
                new InfrastructureActionDryRunRequest("STOP_EC2_INSTANCE", ec2.getId(), null, Map.of("unknownOption", "secret-val")),
                0, now
        );
        assertEquals(InfrastructureActionStatus.INVALID_REQUEST, unknownKey.status());
        assertTrue(unknownKey.proposedChanges().isEmpty());
        assertFalse(unknownKey.validationErrors().stream().anyMatch(e -> e.contains("secret-val")));

        // Nested forbidden key, alternate casing, and forbidden key inside a list/map under SG action
        CloudResource sg = resource(connId, "SECURITY_GROUP", "sg-2", "sg2", "ACTIVE", Map.of());
        InfrastructureActionDescriptor sgDesc = registry.getDescriptor(InfrastructureActionType.MODIFY_SECURITY_GROUP_INGRESS);

        InfrastructureActionPlanResponse nestedForbidden = engine.buildDryRunPlan(
                orgId, conn, sg, sgDesc,
                new InfrastructureActionDryRunRequest(
                        "MODIFY_SECURITY_GROUP_INGRESS", sg.getId(), null,
                        Map.of(
                                "ruleAction", "RESTRICT",
                                "cidr", "10.0.0.0/24",
                                "protocol", "tcp",
                                "portRange", "443",
                                "AWS_SECRET_ACCESS_KEY", "do-not-echo"
                        )
                ),
                0, now
        );
        assertEquals(InfrastructureActionStatus.INVALID_REQUEST, nestedForbidden.status());
        assertFalse(nestedForbidden.validationErrors().stream().anyMatch(e -> e.contains("do-not-echo")));

        InfrastructureActionPlanResponse listNestedForbidden = engine.buildDryRunPlan(
                orgId, conn, sg, sgDesc,
                new InfrastructureActionDryRunRequest(
                        "MODIFY_SECURITY_GROUP_INGRESS", sg.getId(), null,
                        Map.of(
                                "ruleAction", "RESTRICT",
                                "cidr", "10.0.0.0/24",
                                "protocol", "tcp",
                                "portRange", List.of(Map.of("SHELL_SCRIPT", "rm -rf"), Map.of("command", "aws ec2"))
                        )
                ),
                0, now
        );
        assertEquals(InfrastructureActionStatus.INVALID_REQUEST, listNestedForbidden.status());

        // Deeply nested structure (> MAX_PARAM_DEPTH)
        Map<String, Object> deep = Map.of("a", Map.of("b", Map.of("c", Map.of("d", Map.of("e", "too-deep")))));
        InfrastructureActionPlanResponse deepRes = engine.buildDryRunPlan(
                orgId, conn, sg, sgDesc,
                new InfrastructureActionDryRunRequest(
                        "MODIFY_SECURITY_GROUP_INGRESS", sg.getId(), null,
                        Map.of("ruleAction", "RESTRICT", "cidr", "10.0.0.0/24", "protocol", "tcp", "portRange", deep)
                ),
                0, now
        );
        assertEquals(InfrastructureActionStatus.INVALID_REQUEST, deepRes.status());

        // Cross-tenant boundary still throws
        CloudConnection otherOrgConn = connection(UUID.randomUUID(), connId);
        assertThrows(IllegalArgumentException.class, () -> engine.buildDryRunPlan(
                orgId, otherOrgConn, ec2, stopDesc,
                new InfrastructureActionDryRunRequest("STOP_EC2_INSTANCE", ec2.getId(), null, Map.of()), 0, now
        ));
    }

    private CloudConnection connection(UUID org, UUID id) {
        CloudConnection c = new CloudConnection();
        c.setId(id);
        c.setOrganizationId(org);
        c.setConnectionName("AWS Lab");
        c.setProvider("AWS");
        c.setRegion("ap-south-1");
        c.setSyncStatus("SUCCESS");
        c.setLastSuccessfulSyncAt(now.minusMinutes(5));
        return c;
    }

    private CloudResource resource(
            UUID connectionId, String type, String externalId, String name, String lifecycle, Map<String, Object> details) {
        CloudResource r = new CloudResource();
        r.setId(UUID.randomUUID());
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
}
