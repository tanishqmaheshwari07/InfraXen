package com.infraxen.cloud.remediation;

import com.infraxen.cloud.dto.RemediationImpactResponse;
import com.infraxen.cloud.entity.CloudFinding;
import com.infraxen.cloud.entity.CloudFindingSeverity;
import com.infraxen.cloud.entity.CloudFindingStatus;
import com.infraxen.cloud.entity.CloudResource;
import com.infraxen.cloud.entity.CloudResourceRelationship;
import org.junit.jupiter.api.Test;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ChangeImpactAnalyzerTest {

    private final ChangeImpactAnalyzer analyzer = new ChangeImpactAnalyzer();
    private final UUID orgId = UUID.randomUUID();
    private final UUID connId = UUID.randomUUID();
    private final OffsetDateTime now = OffsetDateTime.now();

    @Test
    void analyze_isolatedResourceReturnsLowImpactAndNoExecution() {
        CloudResource volume = resource("EBS_VOLUME", "vol-1", "orphan-vol", "ACTIVE");
        CloudFinding finding = finding(volume.getId(), "EBS_POTENTIALLY_UNATTACHED");

        RemediationImpactResponse res = analyzer.analyze(
                finding, volume, List.of(volume), List.of(), 2, now
        );

        assertEquals(ImpactLevel.LOW, res.impactScope());
        assertEquals(AnalysisCompleteness.COMPLETE, res.completeness());
        assertEquals(0, res.totalPotentiallyAffectedCount());
        assertTrue(res.directlyAffectedResources().isEmpty());
        assertTrue(res.indirectlyAffectedResources().isEmpty());
        assertFalse(res.executionSupported());
        assertTrue(res.warnings().stream().anyMatch(w -> w.contains("estimate")));
    }

    @Test
    void analyze_multiHopCyclesAndDirectionalityPreservePathsAndDepthBounds() {
        CloudResource ec2 = resource("EC2_INSTANCE", "i-1", "web-01", "ACTIVE");
        CloudResource sg = resource("SECURITY_GROUP", "sg-1", "web-sg", "ACTIVE");
        CloudResource subnet = resource("SUBNET", "subnet-1", "pub-a", "ACTIVE");
        CloudResource vpc = resource("VPC", "vpc-1", "main-vpc", "ACTIVE");
        CloudResource otherEc2 = resource("EC2_INSTANCE", "i-2", "api-01", "ACTIVE");

        // Cycle: ec2 -> sg -> vpc <- subnet <- ec2, plus incoming edge otherEc2 -> sg
        List<CloudResourceRelationship> rels = List.of(
                edge(orgId, connId, ec2.getId(), sg.getId(), "USES_SECURITY_GROUP"),
                edge(orgId, connId, sg.getId(), vpc.getId(), "BELONGS_TO_VPC"),
                edge(orgId, connId, ec2.getId(), subnet.getId(), "LOCATED_IN_SUBNET"),
                edge(orgId, connId, subnet.getId(), vpc.getId(), "BELONGS_TO_VPC"),
                edge(orgId, connId, otherEc2.getId(), sg.getId(), "USES_SECURITY_GROUP"),
                // Cross-tenant / cross-connection noise must be ignored
                edge(UUID.randomUUID(), connId, sg.getId(), UUID.randomUUID(), "BELONGS_TO_VPC"),
                edge(orgId, UUID.randomUUID(), sg.getId(), UUID.randomUUID(), "BELONGS_TO_VPC")
        );

        CloudFinding sgFinding = finding(sg.getId(), "SECURITY_GROUP_UNRESTRICTED_INGRESS_IN_USE");
        List<CloudResource> inventory = List.of(ec2, sg, subnet, vpc, otherEc2);

        // Depth 1: only direct neighbors (ec2, otherEc2, vpc)
        RemediationImpactResponse depth1 = analyzer.analyze(
                sgFinding, sg, inventory, rels, 1, now
        );
        assertEquals(1, depth1.maxTraversalDepth());
        assertEquals(1, depth1.maxDepthReached());
        assertEquals(3, depth1.directlyAffectedResources().size());
        assertEquals(0, depth1.indirectlyAffectedResources().size());
        assertEquals(ImpactLevel.HIGH, depth1.impactScope());
        assertFalse(depth1.executionSupported());

        // Depth 2: adds subnet via vpc/ec2 without duplicating visited nodes
        RemediationImpactResponse depth2 = analyzer.analyze(
                sgFinding, sg, inventory, rels, 2, now
        );
        assertEquals(2, depth2.maxDepthReached());
        assertEquals(3, depth2.directlyAffectedResources().size());
        assertEquals(1, depth2.indirectlyAffectedResources().size());
        assertEquals(4, depth2.totalPotentiallyAffectedCount());
        assertEquals(2, depth2.indirectlyAffectedResources().get(0).relationshipPath().size());

        // Verify deterministic ordering & direction tracking
        assertTrue(depth2.directlyAffectedResources().stream()
                .anyMatch(item -> item.resourceId().equals(ec2.getId())
                        && "INCOMING".equals(item.relationshipPath().get(0).direction())));
        assertTrue(depth2.directlyAffectedResources().stream()
                .anyMatch(item -> item.resourceId().equals(vpc.getId())
                        && "OUTGOING".equals(item.relationshipPath().get(0).direction())));

        // Depth clamping (99 -> MAX_ALLOWED_DEPTH = 4)
        RemediationImpactResponse clamped = analyzer.analyze(
                sgFinding, sg, inventory, rels, 99, now
        );
        assertEquals(ChangeImpactAnalyzer.MAX_ALLOWED_DEPTH, clamped.maxTraversalDepth());
    }

    @Test
    void analyze_missingTargetOrIncompleteRelationshipsReportUnknownOrPartial() {
        CloudFinding connectionFinding = finding(null, "INVENTORY_POTENTIALLY_STALE");
        RemediationImpactResponse noTarget = analyzer.analyze(
                connectionFinding, null, List.of(), List.of(), 2, now
        );
        assertEquals(ImpactLevel.UNKNOWN, noTarget.impactScope());
        assertEquals(AnalysisCompleteness.INCOMPLETE, noTarget.completeness());
        assertFalse(noTarget.warnings().isEmpty());

        CloudResource unknownType = resource(null, "custom-1", "mystery", "ACTIVE");
        UUID missingNeighborId = UUID.randomUUID();
        CloudFinding unknownFinding = finding(unknownType.getId(), "CUSTOM_RULE");
        RemediationImpactResponse partial = analyzer.analyze(
                unknownFinding,
                unknownType,
                List.of(unknownType),
                List.of(edge(orgId, connId, unknownType.getId(), missingNeighborId, "CUSTOM_EDGE")),
                2,
                now
        );
        assertEquals("UNKNOWN", partial.targetResourceType());
        assertEquals(AnalysisCompleteness.PARTIAL, partial.completeness());
        assertEquals(ImpactLevel.UNKNOWN, partial.impactScope());
        assertFalse(partial.executionSupported());
    }

    @Test
    void analyze_resourceCapSetsTruncatedPartialAndWarning() {
        CloudResource vpc = resource("VPC", "vpc-cap", "cap-vpc", "ACTIVE");
        List<CloudResource> inventory = new java.util.ArrayList<>();
        inventory.add(vpc);
        List<CloudResourceRelationship> rels = new java.util.ArrayList<>();

        for (int i = 0; i < ChangeImpactAnalyzer.MAX_AFFECTED_RESOURCES + 10; i++) {
            CloudResource ec2 = resource("EC2_INSTANCE", "i-cap-" + i, "node-" + i, "ACTIVE");
            inventory.add(ec2);
            rels.add(edge(orgId, connId, ec2.getId(), vpc.getId(), "RUNS_IN_VPC"));
        }

        CloudFinding finding = finding(vpc.getId(), "EC2_PUBLIC_EXPOSURE_PATH");
        RemediationImpactResponse res = analyzer.analyze(finding, vpc, inventory, rels, 2, now);

        assertTrue(res.truncated());
        assertEquals(AnalysisCompleteness.PARTIAL, res.completeness());
        assertEquals(ImpactLevel.HIGH, res.impactScope());
        assertEquals(ChangeImpactAnalyzer.MAX_AFFECTED_RESOURCES, res.totalPotentiallyAffectedCount());
        assertTrue(res.warnings().stream().anyMatch(w -> w.contains("cap of " + ChangeImpactAnalyzer.MAX_AFFECTED_RESOURCES)));
        assertTrue(res.warnings().stream().anyMatch(w -> w.contains("Bidirectional graph traversal")));
        assertTrue(res.warnings().stream().anyMatch(w -> w.contains("Shared VPC")));
    }

    @Test
    void analyze_selfLoopsAndDuplicateEdgesDoNotDuplicateCounts() {
        CloudResource sg = resource("SECURITY_GROUP", "sg-dup", "dup-sg", "ACTIVE");
        CloudResource ec2 = resource("EC2_INSTANCE", "i-dup", "dup-ec2", "ACTIVE");

        List<CloudResourceRelationship> rels = List.of(
                edge(orgId, connId, sg.getId(), sg.getId(), "SELF_REF"),
                edge(orgId, connId, ec2.getId(), sg.getId(), "USES_SECURITY_GROUP"),
                edge(orgId, connId, ec2.getId(), sg.getId(), "USES_SECURITY_GROUP")
        );

        CloudFinding finding = finding(sg.getId(), "SECURITY_GROUP_UNRESTRICTED_INGRESS_IN_USE");
        RemediationImpactResponse res = analyzer.analyze(
                finding, sg, List.of(sg, ec2), rels, 4, now
        );

        assertEquals(1, res.totalPotentiallyAffectedCount());
        assertEquals(1, res.directlyAffectedResources().size());
        assertEquals(0, res.indirectlyAffectedResources().size());
        assertEquals(ImpactLevel.HIGH, res.impactScope());
    }

    private CloudResource resource(String type, String externalId, String name, String lifecycle) {
        CloudResource r = new CloudResource();
        r.setId(UUID.randomUUID());
        r.setCloudConnectionId(connId);
        r.setProvider("AWS");
        r.setResourceType(type);
        r.setExternalResourceId(externalId);
        r.setResourceName(name);
        r.setRegion("ap-south-1");
        r.setStatus("active");
        r.setLifecycleStatus(lifecycle);
        return r;
    }

    private CloudFinding finding(UUID resourceId, String ruleId) {
        CloudFinding f = new CloudFinding();
        f.setId(UUID.randomUUID());
        f.setOrganizationId(orgId);
        f.setCloudConnectionId(connId);
        f.setResourceId(resourceId);
        f.setRuleId(ruleId);
        f.setFindingType("TEST");
        f.setSeverity(CloudFindingSeverity.HIGH);
        f.setTitle("Finding " + ruleId);
        f.setDescription("Desc");
        f.setStatus(CloudFindingStatus.OPEN);
        f.setEvidence(Map.of());
        return f;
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
