package com.infraxen.cloud.findings;

import com.infraxen.cloud.entity.CloudConnection;
import com.infraxen.cloud.entity.CloudFindingSeverity;
import com.infraxen.cloud.entity.CloudResource;
import com.infraxen.cloud.entity.CloudResourceRelationship;
import com.infraxen.cloud.findings.rules.MissingSubnetRelationshipRule;
import com.infraxen.cloud.findings.rules.MissingVpcRelationshipRule;
import com.infraxen.cloud.findings.rules.StaleInventoryRule;
import com.infraxen.cloud.findings.rules.UnattachedEbsVolumeRule;
import com.infraxen.cloud.findings.rules.UnattachedNetworkInterfaceRule;
import com.infraxen.cloud.service.impl.CloudResourceRelationshipReconciler;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DeterministicFindingsEngineTest {

    private UUID orgId;
    private UUID connectionId;
    private OffsetDateTime now;
    private DeterministicFindingsEngine engine;

    @BeforeEach
    void setUp() {
        orgId = UUID.randomUUID();
        connectionId = UUID.randomUUID();
        now = OffsetDateTime.now();

        engine = new DeterministicFindingsEngine(
                null,
                null,
                null,
                List.of(
                        new UnattachedEbsVolumeRule(),
                        new MissingVpcRelationshipRule(),
                        new MissingSubnetRelationshipRule(),
                        new StaleInventoryRule(),
                        new UnattachedNetworkInterfaceRule()
                )
        );
    }

    @Test
    void unattachedEbsVolumeRule_flagsAvailableUnattachedAndPreventsFalsePositives() {
        CloudConnection conn = syncedConnection("SUCCESS", now.minusMinutes(10));

        CloudResource unattachedVol = resource("EBS_VOLUME", "vol-unattached", "available", "ACTIVE", Map.of(
                "volumeType", "gp3",
                "sizeGiB", 50,
                "availabilityZone", "ap-south-1a",
                "encrypted", true,
                "attachedInstanceIds", List.of()
        ));
        CloudResource inUseVol = resource("EBS_VOLUME", "vol-inuse", "in-use", "ACTIVE", Map.of(
                "attachedInstanceIds", List.of("i-123")
        ));
        CloudResource edgeAttachedAvailableVol = resource("EBS_VOLUME", "vol-edge", "available", "ACTIVE", Map.of(
                "attachedInstanceIds", List.of()
        ));
        CloudResource missingMetadataVol = resource("EBS_VOLUME", "vol-nometa", "available", "ACTIVE", Map.of());
        CloudResource ec2 = resource("EC2_INSTANCE", "i-123", "running", "ACTIVE", Map.of());

        CloudResourceRelationship edge = relationship(
                ec2.getId(), edgeAttachedAvailableVol.getId(), CloudResourceRelationshipReconciler.REL_ATTACHED_VOLUME);

        FindingEvaluationContext ctx = new FindingEvaluationContext(
                conn,
                List.of(unattachedVol, inUseVol, edgeAttachedAvailableVol, missingMetadataVol, ec2),
                List.of(edge),
                now
        );

        List<EvaluatedFinding> findings = new UnattachedEbsVolumeRule().evaluate(ctx);
        assertEquals(1, findings.size());
        EvaluatedFinding f = findings.get(0);
        assertEquals(unattachedVol.getId(), f.resourceId());
        assertEquals(CloudFindingSeverity.MEDIUM, f.severity());
        assertEquals("COST_OBSERVATION", f.findingType());
        assertEquals("vol-unattached", f.evidence().get("volumeId"));
        assertFalse(f.description().toLowerCase().contains("automatically delete"));
    }

    @Test
    void missingVpcAndSubnetRules_detectUnresolvedReferencesAndSkipResolvedOrUnsupported() {
        CloudConnection conn = syncedConnection("SUCCESS", now.minusMinutes(5));

        CloudResource vpc = resource("VPC", "vpc-001", "available", "ACTIVE", Map.of());
        CloudResource subnet = resource("SUBNET", "subnet-001", "available", "ACTIVE", Map.of("vpcId", "vpc-001"));
        CloudResource resolvedEc2 = resource("EC2_INSTANCE", "i-resolved", "running", "ACTIVE", Map.of(
                "vpcId", "vpc-001",
                "subnetId", "subnet-001"
        ));
        CloudResource missingRefsEc2 = resource("EC2_INSTANCE", "i-missing", "running", "ACTIVE", Map.of(
                "vpcId", "vpc-missing",
                "subnetId", "subnet-missing"
        ));
        CloudResource s3 = resource("S3_BUCKET", "my-bucket", "ACTIVE", "ACTIVE", Map.of("bucketRegion", "ap-south-1"));

        List<CloudResourceRelationship> rels = List.of(
                relationship(subnet.getId(), vpc.getId(), CloudResourceRelationshipReconciler.REL_BELONGS_TO_VPC),
                relationship(resolvedEc2.getId(), vpc.getId(), CloudResourceRelationshipReconciler.REL_RUNS_IN_VPC),
                relationship(resolvedEc2.getId(), subnet.getId(), CloudResourceRelationshipReconciler.REL_LOCATED_IN_SUBNET)
        );

        FindingEvaluationContext ctx = new FindingEvaluationContext(
                conn,
                List.of(vpc, subnet, resolvedEc2, missingRefsEc2, s3),
                rels,
                now
        );

        List<EvaluatedFinding> vpcFindings = new MissingVpcRelationshipRule().evaluate(ctx);
        assertEquals(1, vpcFindings.size());
        assertEquals(missingRefsEc2.getId(), vpcFindings.get(0).resourceId());
        assertEquals("vpc-missing", vpcFindings.get(0).evidence().get("missingVpcId"));

        List<EvaluatedFinding> subnetFindings = new MissingSubnetRelationshipRule().evaluate(ctx);
        assertEquals(1, subnetFindings.size());
        assertEquals(missingRefsEc2.getId(), subnetFindings.get(0).resourceId());
        assertEquals("subnet-missing", subnetFindings.get(0).evidence().get("missingSubnetId"));
    }

    @Test
    void staleInventoryRule_skipsWhileSyncRunningAndDetectsOutdatedSyncAndStaleResources() {
        CloudConnection runningConn = syncedConnection("IN_PROGRESS", now.minusDays(3));
        CloudResource staleResource = resource("EC2_INSTANCE", "i-stale", "running", "STALE", Map.of());

        FindingEvaluationContext runningCtx = new FindingEvaluationContext(
                runningConn, List.of(staleResource), List.of(), now);
        assertTrue(new StaleInventoryRule().evaluate(runningCtx).isEmpty());

        CloudConnection staleConn = syncedConnection("FAILED", now.minusHours(30));
        FindingEvaluationContext staleCtx = new FindingEvaluationContext(
                staleConn, List.of(staleResource), List.of(), now);

        List<EvaluatedFinding> findings = new StaleInventoryRule().evaluate(staleCtx);
        assertEquals(2, findings.size());

        EvaluatedFinding connFinding = findings.stream()
                .filter(f -> f.resourceId() == null)
                .findFirst().orElseThrow();
        assertEquals(StaleInventoryRule.RULE_ID, connFinding.ruleId());
        assertEquals("STALE_INVENTORY", connFinding.findingType());
        assertEquals(CloudFindingSeverity.INFO, connFinding.severity());
        assertNull(connFinding.resourceId());

        EvaluatedFinding resFinding = findings.stream()
                .filter(f -> staleResource.getId().equals(f.resourceId()))
                .findFirst().orElseThrow();
        assertEquals(StaleInventoryRule.RESOURCE_RULE_ID, resFinding.ruleId());
        assertEquals("STALE", resFinding.evidence().get("lifecycleStatus"));
    }

    @Test
    void unattachedNetworkInterfaceRule_flagsAvailableInterfaceAndSkipsManagedOrAttached() {
        CloudConnection conn = syncedConnection("SUCCESS", now.minusMinutes(5));

        CloudResource unusedEni = resource("NETWORK_INTERFACE", "eni-unused", "available", "ACTIVE", Map.of(
                "status", "available",
                "interfaceType", "interface",
                "attachedInstanceId", "",
                "vpcId", "vpc-001",
                "subnetId", "subnet-001"
        ));
        CloudResource managedNatEni = resource("NETWORK_INTERFACE", "eni-nat", "available", "ACTIVE", Map.of(
                "status", "available",
                "interfaceType", "nat_gateway",
                "attachedInstanceId", ""
        ));
        CloudResource attachedEni = resource("NETWORK_INTERFACE", "eni-used", "in-use", "ACTIVE", Map.of(
                "status", "in-use",
                "interfaceType", "interface",
                "attachedInstanceId", "i-123"
        ));

        FindingEvaluationContext ctx = new FindingEvaluationContext(
                conn,
                List.of(unusedEni, managedNatEni, attachedEni),
                List.of(),
                now
        );

        List<EvaluatedFinding> findings = new UnattachedNetworkInterfaceRule().evaluate(ctx);
        assertEquals(1, findings.size());
        assertEquals(unusedEni.getId(), findings.get(0).resourceId());
        assertEquals("UNUSED_NETWORK_RESOURCE", findings.get(0).findingType());
        assertEquals("eni-unused", findings.get(0).evidence().get("networkInterfaceId"));
    }

    @Test
    void engine_skipsAllAttachmentAndTopologyRulesBeforeFirstSuccessfulSync() {
        CloudConnection neverSynced = syncedConnection("NEVER_SYNCED", null);
        CloudResource vol = resource("EBS_VOLUME", "vol-1", "available", "ACTIVE", Map.of(
                "attachedInstanceIds", List.of()
        ));
        CloudResource ec2 = resource("EC2_INSTANCE", "i-1", "running", "ACTIVE", Map.of(
                "vpcId", "vpc-missing",
                "subnetId", "subnet-missing"
        ));

        FindingEvaluationContext ctx = new FindingEvaluationContext(
                neverSynced, List.of(vol, ec2), List.of(), now);

        List<EvaluatedFinding> findings = engine.evaluateContext(ctx);
        assertTrue(findings.isEmpty());
    }

    private CloudConnection syncedConnection(String syncStatus, OffsetDateTime lastSuccess) {
        CloudConnection conn = new CloudConnection();
        conn.setId(connectionId);
        conn.setOrganizationId(orgId);
        conn.setConnectionName("AWS Mumbai Lab");
        conn.setProvider("AWS");
        conn.setRegion("ap-south-1");
        conn.setStatus("ACTIVE");
        conn.setSyncStatus(syncStatus);
        conn.setLastSuccessfulSyncAt(lastSuccess);
        return conn;
    }

    private CloudResource resource(
            String type,
            String externalId,
            String status,
            String lifecycleStatus,
            Map<String, Object> details) {
        CloudResource r = new CloudResource();
        r.setId(UUID.randomUUID());
        r.setCloudConnectionId(connectionId);
        r.setProvider("AWS");
        r.setResourceType(type);
        r.setExternalResourceId(externalId);
        r.setResourceName(externalId);
        r.setRegion("ap-south-1");
        r.setStatus(status);
        r.setLifecycleStatus(lifecycleStatus);
        r.setDetails(details);
        return r;
    }

    private CloudResourceRelationship relationship(UUID sourceId, UUID targetId, String type) {
        CloudResourceRelationship rel = new CloudResourceRelationship();
        rel.setId(UUID.randomUUID());
        rel.setOrganizationId(orgId);
        rel.setCloudConnectionId(connectionId);
        rel.setSourceResourceId(sourceId);
        rel.setTargetResourceId(targetId);
        rel.setRelationshipType(type);
        return rel;
    }
}
