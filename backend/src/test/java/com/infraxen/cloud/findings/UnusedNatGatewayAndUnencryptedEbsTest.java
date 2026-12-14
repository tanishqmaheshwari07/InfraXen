package com.infraxen.cloud.findings;

import com.infraxen.cloud.dto.CloudRiskScoreResponse;
import com.infraxen.cloud.entity.CloudConnection;
import com.infraxen.cloud.entity.CloudFinding;
import com.infraxen.cloud.entity.CloudFindingSeverity;
import com.infraxen.cloud.entity.CloudFindingStatus;
import com.infraxen.cloud.entity.CloudResource;
import com.infraxen.cloud.entity.CloudResourceRelationship;
import com.infraxen.cloud.findings.rules.UnencryptedAttachedEbsRule;
import com.infraxen.cloud.findings.rules.UnusedNatGatewayRule;
import com.infraxen.cloud.repository.CloudFindingRepository;
import com.infraxen.cloud.risk.RiskScoringPolicy;
import com.infraxen.cloud.service.impl.CloudResourceRelationshipReconciler;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class UnusedNatGatewayAndUnencryptedEbsTest {

    private UUID orgId;
    private UUID connectionId;
    private UUID otherConnectionId;
    private OffsetDateTime now;
    private UnusedNatGatewayRule natRule;
    private UnencryptedAttachedEbsRule ebsRule;

    @BeforeEach
    void setUp() {
        orgId = UUID.randomUUID();
        connectionId = UUID.randomUUID();
        otherConnectionId = UUID.randomUUID();
        now = OffsetDateTime.now();
        natRule = new UnusedNatGatewayRule();
        ebsRule = new UnencryptedAttachedEbsRule();
    }

    @Test
    void p4_unusedNatWithCompleteRouteTableVisibility_emitsMediumCostObservation() {
        CloudConnection conn = syncedConnection();
        CloudResource vpc = resource("VPC", "vpc-1", "available", "ACTIVE", Map.of());
        CloudResource nat = resource("NAT_GATEWAY", "nat-unused", "available", "ACTIVE", Map.of(
                "vpcId", "vpc-1",
                "subnetId", "subnet-pub",
                "state", "available",
                "connectivityType", "public"
        ));
        CloudResource rt = resource("ROUTE_TABLE", "rtb-1", "ACTIVE", "ACTIVE", Map.of(
                "vpcId", "vpc-1",
                "routes", List.of(Map.of("destinationCidrBlock", "10.0.0.0/16", "gatewayId", "local", "state", "active"))
        ));

        FindingEvaluationContext ctx = new FindingEvaluationContext(
                conn,
                List.of(vpc, nat, rt),
                List.of(
                        rel(nat, vpc, CloudResourceRelationshipReconciler.REL_BELONGS_TO_VPC),
                        rel(rt, vpc, CloudResourceRelationshipReconciler.REL_BELONGS_TO_VPC)
                ),
                now
        );

        List<EvaluatedFinding> findings = natRule.evaluate(ctx);
        assertEquals(1, findings.size());
        EvaluatedFinding f = findings.get(0);
        assertEquals(UnusedNatGatewayRule.RULE_ID, f.ruleId());
        assertEquals(UnusedNatGatewayRule.FINDING_TYPE, f.findingType());
        assertEquals(CloudFindingSeverity.MEDIUM, f.severity());
        assertEquals("nat-unused", f.evidence().get("natGatewayId"));
        assertEquals("vpc-1", f.evidence().get("vpcId"));
        assertEquals("subnet-pub", f.evidence().get("subnetId"));
        assertEquals("available", f.evidence().get("natState"));
        assertEquals(List.of("rtb-1"), f.evidence().get("checkedRouteTableIds"));
        assertEquals("NO_ACTIVE_ROUTE_REFERENCE", f.evidence().get("routeUsageResult"));
        assertNotNull(f.evidence().get("visibilityLimitations"));
        assertFalse(f.description().toLowerCase().contains("automatically delete"));
    }

    @Test
    void p4_natReferencedByActiveRouteTable_orInactiveOrIncompleteVisibility_emitsNoFinding() {
        CloudConnection conn = syncedConnection();
        CloudResource vpc = resource("VPC", "vpc-1", "available", "ACTIVE", Map.of());

        // 1. Referenced NAT -> not unused
        CloudResource usedNat = resource("NAT_GATEWAY", "nat-used", "available", "ACTIVE", Map.of(
                "vpcId", "vpc-1", "state", "available"));
        CloudResource rtUsed = resource("ROUTE_TABLE", "rtb-used", "ACTIVE", "ACTIVE", Map.of(
                "vpcId", "vpc-1",
                "routes", List.of(Map.of("destinationCidrBlock", "0.0.0.0/0", "natGatewayId", "nat-used", "state", "active"))
        ));
        FindingEvaluationContext usedCtx = new FindingEvaluationContext(
                conn,
                List.of(vpc, usedNat, rtUsed),
                List.of(
                        rel(usedNat, vpc, CloudResourceRelationshipReconciler.REL_BELONGS_TO_VPC),
                        rel(rtUsed, vpc, CloudResourceRelationshipReconciler.REL_BELONGS_TO_VPC),
                        rel(rtUsed, usedNat, CloudResourceRelationshipReconciler.REL_ROUTES_TO_NAT_GATEWAY)
                ),
                now
        );
        assertTrue(natRule.evaluate(usedCtx).isEmpty());

        // 2. Inactive NAT (deleting / STALE) -> ignored
        CloudResource deletingNat = resource("NAT_GATEWAY", "nat-del", "deleting", "ACTIVE", Map.of(
                "vpcId", "vpc-1", "state", "deleting"));
        CloudResource staleNat = resource("NAT_GATEWAY", "nat-stale", "available", "STALE", Map.of(
                "vpcId", "vpc-1", "state", "available"));
        CloudResource rtEmpty = resource("ROUTE_TABLE", "rtb-empty", "ACTIVE", "ACTIVE", Map.of(
                "vpcId", "vpc-1", "routes", List.of()));
        FindingEvaluationContext inactiveNatCtx = new FindingEvaluationContext(
                conn,
                List.of(vpc, deletingNat, staleNat, rtEmpty),
                List.of(
                        rel(deletingNat, vpc, CloudResourceRelationshipReconciler.REL_BELONGS_TO_VPC),
                        rel(staleNat, vpc, CloudResourceRelationshipReconciler.REL_BELONGS_TO_VPC),
                        rel(rtEmpty, vpc, CloudResourceRelationshipReconciler.REL_BELONGS_TO_VPC)
                ),
                now
        );
        assertTrue(natRule.evaluate(inactiveNatCtx).isEmpty());

        // 3. Missing route tables or inactive route table or missing routes metadata -> ignored
        CloudResource unusedNat = resource("NAT_GATEWAY", "nat-orphan-rt", "available", "ACTIVE", Map.of(
                "vpcId", "vpc-1", "state", "available"));
        CloudResource staleRt = resource("ROUTE_TABLE", "rtb-stale", "ACTIVE", "STALE", Map.of(
                "vpcId", "vpc-1", "routes", List.of()));
        FindingEvaluationContext noActiveRtCtx = new FindingEvaluationContext(
                conn,
                List.of(vpc, unusedNat, staleRt),
                List.of(
                        rel(unusedNat, vpc, CloudResourceRelationshipReconciler.REL_BELONGS_TO_VPC),
                        rel(staleRt, vpc, CloudResourceRelationshipReconciler.REL_BELONGS_TO_VPC)
                ),
                now
        );
        assertTrue(natRule.evaluate(noActiveRtCtx).isEmpty());

        CloudResource rtNoRoutesMeta = resource("ROUTE_TABLE", "rtb-nometa", "ACTIVE", "ACTIVE", Map.of("vpcId", "vpc-1"));
        FindingEvaluationContext incompleteRtCtx = new FindingEvaluationContext(
                conn,
                List.of(vpc, unusedNat, rtNoRoutesMeta),
                List.of(
                        rel(unusedNat, vpc, CloudResourceRelationshipReconciler.REL_BELONGS_TO_VPC),
                        rel(rtNoRoutesMeta, vpc, CloudResourceRelationshipReconciler.REL_BELONGS_TO_VPC)
                ),
                now
        );
        assertTrue(natRule.evaluate(incompleteRtCtx).isEmpty());

        // 4. Missing VPC relationship or cross-connection VPC -> ignored
        CloudResource foreignVpc = resource("VPC", "vpc-1", "available", "ACTIVE", Map.of());
        foreignVpc.setCloudConnectionId(otherConnectionId);
        FindingEvaluationContext crossConnCtx = new FindingEvaluationContext(
                conn,
                List.of(foreignVpc, unusedNat, rtEmpty),
                List.of(
                        rel(unusedNat, foreignVpc, CloudResourceRelationshipReconciler.REL_BELONGS_TO_VPC),
                        rel(rtEmpty, foreignVpc, CloudResourceRelationshipReconciler.REL_BELONGS_TO_VPC)
                ),
                now
        );
        assertTrue(natRule.evaluate(crossConnCtx).isEmpty());
        // 5. Blackhole route to available NAT does not suppress unused NAT finding
        CloudResource rtBlackhole = resource("ROUTE_TABLE", "rtb-bh", "ACTIVE", "ACTIVE", Map.of(
                "vpcId", "vpc-1",
                "routes", List.of(Map.of("destinationCidrBlock", "0.0.0.0/0", "natGatewayId", "nat-bh", "state", "blackhole"))
        ));
        CloudResource natBlackhole = resource("NAT_GATEWAY", "nat-bh", "available", "ACTIVE", Map.of(
                "vpcId", "vpc-1", "state", "available"));
        FindingEvaluationContext bhCtx = new FindingEvaluationContext(
                conn,
                List.of(vpc, natBlackhole, rtBlackhole),
                List.of(
                        rel(natBlackhole, vpc, CloudResourceRelationshipReconciler.REL_BELONGS_TO_VPC),
                        rel(rtBlackhole, vpc, CloudResourceRelationshipReconciler.REL_BELONGS_TO_VPC),
                        rel(rtBlackhole, natBlackhole, CloudResourceRelationshipReconciler.REL_ROUTES_TO_NAT_GATEWAY)
                ),
                now
        );
        List<EvaluatedFinding> bhFindings = natRule.evaluate(bhCtx);
        assertEquals(1, bhFindings.size());
        assertEquals("nat-bh", bhFindings.get(0).evidence().get("natGatewayId"));
    }

    @Test
    void p4_lifecycleRecurrenceAndResolution() {
        List<CloudFinding> store = new ArrayList<>();
        CloudFindingRepository repo = inMemoryRepo(store);
        CloudFindingsReconciler reconciler = new CloudFindingsReconciler(repo);

        CloudConnection conn = syncedConnection();
        CloudResource vpc = resource("VPC", "vpc-1", "available", "ACTIVE", Map.of());
        CloudResource nat = resource("NAT_GATEWAY", "nat-1", "available", "ACTIVE", Map.of(
                "vpcId", "vpc-1", "state", "available"));
        CloudResource rt = resource("ROUTE_TABLE", "rtb-1", "ACTIVE", "ACTIVE", Map.of(
                "vpcId", "vpc-1", "routes", List.of()));

        List<EvaluatedFinding> eval1 = natRule.evaluate(new FindingEvaluationContext(
                conn, List.of(vpc, nat, rt),
                List.of(
                        rel(nat, vpc, CloudResourceRelationshipReconciler.REL_BELONGS_TO_VPC),
                        rel(rt, vpc, CloudResourceRelationshipReconciler.REL_BELONGS_TO_VPC)
                ), now));
        reconciler.reconcile(orgId, connectionId, eval1, now);
        assertEquals(1, store.size());
        store.get(0).setStatus(CloudFindingStatus.ACKNOWLEDGED);

        reconciler.reconcile(orgId, connectionId, eval1, now.plusHours(1));
        assertEquals(CloudFindingStatus.ACKNOWLEDGED, store.get(0).getStatus());
        assertEquals(now, store.get(0).getFirstDetectedAt());

        // Route added to NAT -> auto-resolved
        List<EvaluatedFinding> eval2 = natRule.evaluate(new FindingEvaluationContext(
                conn, List.of(vpc, nat, rt),
                List.of(
                        rel(nat, vpc, CloudResourceRelationshipReconciler.REL_BELONGS_TO_VPC),
                        rel(rt, vpc, CloudResourceRelationshipReconciler.REL_BELONGS_TO_VPC),
                        rel(rt, nat, CloudResourceRelationshipReconciler.REL_ROUTES_TO_NAT_GATEWAY)
                ), now.plusHours(2)));
        reconciler.reconcile(orgId, connectionId, eval2, now.plusHours(2));
        assertEquals(CloudFindingStatus.RESOLVED, store.get(0).getStatus());
        assertNotNull(store.get(0).getResolvedAt());
    }

    @Test
    void p5_unencryptedAttachedVolumes_aggregatesOneFindingPerEc2AndExcludesEncryptedOrMissingMetadata() {
        CloudConnection conn = syncedConnection();
        CloudResource ec2 = resource("EC2_INSTANCE", "i-data", "running", "ACTIVE", Map.of());
        CloudResource unenc1 = resource("EBS_VOLUME", "vol-unenc-1", "in-use", "ACTIVE", Map.of(
                "volumeType", "gp3", "sizeGiB", 50, "encrypted", false));
        CloudResource unenc2 = resource("EBS_VOLUME", "vol-unenc-2", "in-use", "ACTIVE", Map.of(
                "volumeType", "gp2", "sizeGiB", 100, "encrypted", false));
        CloudResource encryptedVol = resource("EBS_VOLUME", "vol-enc", "in-use", "ACTIVE", Map.of(
                "volumeType", "gp3", "sizeGiB", 80, "encrypted", true));
        CloudResource missingMetaVol = resource("EBS_VOLUME", "vol-nometa", "in-use", "ACTIVE", Map.of(
                "volumeType", "gp3", "sizeGiB", 20));
        CloudResource invalidMetaVol = resource("EBS_VOLUME", "vol-invalid", "in-use", "ACTIVE", Map.of(
                "encrypted", "false"));
        CloudResource staleUnencVol = resource("EBS_VOLUME", "vol-stale", "in-use", "STALE", Map.of(
                "encrypted", false));
        CloudResource ec2NoVol = resource("EC2_INSTANCE", "i-empty", "running", "ACTIVE", Map.of());
        CloudResource staleEc2 = resource("EC2_INSTANCE", "i-stale", "stopped", "STALE", Map.of());

        FindingEvaluationContext ctx = new FindingEvaluationContext(
                conn,
                List.of(ec2, unenc1, unenc2, encryptedVol, missingMetaVol, invalidMetaVol, staleUnencVol, ec2NoVol, staleEc2),
                List.of(
                        rel(ec2, unenc1, CloudResourceRelationshipReconciler.REL_ATTACHED_VOLUME),
                        rel(ec2, unenc2, CloudResourceRelationshipReconciler.REL_ATTACHED_VOLUME),
                        rel(ec2, encryptedVol, CloudResourceRelationshipReconciler.REL_ATTACHED_VOLUME),
                        rel(ec2, missingMetaVol, CloudResourceRelationshipReconciler.REL_ATTACHED_VOLUME),
                        rel(ec2, invalidMetaVol, CloudResourceRelationshipReconciler.REL_ATTACHED_VOLUME),
                        rel(ec2, staleUnencVol, CloudResourceRelationshipReconciler.REL_ATTACHED_VOLUME),
                        rel(staleEc2, unenc1, CloudResourceRelationshipReconciler.REL_ATTACHED_VOLUME)
                ),
                now
        );

        List<EvaluatedFinding> findings = ebsRule.evaluate(ctx);
        assertEquals(1, findings.size());
        EvaluatedFinding f = findings.get(0);
        assertEquals(UnencryptedAttachedEbsRule.RULE_ID, f.ruleId());
        assertEquals(UnencryptedAttachedEbsRule.FINDING_TYPE, f.findingType());
        assertEquals(CloudFindingSeverity.MEDIUM, f.severity());
        assertEquals(ec2.getId(), f.resourceId());
        assertEquals("i-data", f.evidence().get("instanceId"));
        assertEquals(2, f.evidence().get("unencryptedVolumeCount"));
        assertEquals(List.of("vol-unenc-1", "vol-unenc-2"), f.evidence().get("attachedVolumeIds"));
        assertEquals(150L, f.evidence().get("totalUnencryptedGiB"));
    }

    @Test
    void p5_crossConnectionIsolationAndLifecycle() {
        CloudConnection conn = syncedConnection();
        CloudResource ec2 = resource("EC2_INSTANCE", "i-local", "running", "ACTIVE", Map.of());
        CloudResource foreignVol = resource("EBS_VOLUME", "vol-foreign", "in-use", "ACTIVE", Map.of("encrypted", false));
        foreignVol.setCloudConnectionId(otherConnectionId);

        FindingEvaluationContext crossCtx = new FindingEvaluationContext(
                conn,
                List.of(ec2, foreignVol),
                List.of(rel(ec2, foreignVol, CloudResourceRelationshipReconciler.REL_ATTACHED_VOLUME)),
                now
        );
        assertTrue(ebsRule.evaluate(crossCtx).isEmpty());

        // Lifecycle test
        List<CloudFinding> store = new ArrayList<>();
        CloudFindingRepository repo = inMemoryRepo(store);
        CloudFindingsReconciler reconciler = new CloudFindingsReconciler(repo);

        CloudResource localVol = resource("EBS_VOLUME", "vol-local", "in-use", "ACTIVE", Map.of("encrypted", false));
        List<EvaluatedFinding> eval1 = ebsRule.evaluate(new FindingEvaluationContext(
                conn, List.of(ec2, localVol),
                List.of(rel(ec2, localVol, CloudResourceRelationshipReconciler.REL_ATTACHED_VOLUME)), now));
        reconciler.reconcile(orgId, connectionId, eval1, now);
        assertEquals(1, store.size());
        store.get(0).setStatus(CloudFindingStatus.ACKNOWLEDGED);

        reconciler.reconcile(orgId, connectionId, eval1, now.plusHours(1));
        assertEquals(CloudFindingStatus.ACKNOWLEDGED, store.get(0).getStatus());

        localVol.setDetails(Map.of("encrypted", true));
        List<EvaluatedFinding> eval2 = ebsRule.evaluate(new FindingEvaluationContext(
                conn, List.of(ec2, localVol),
                List.of(rel(ec2, localVol, CloudResourceRelationshipReconciler.REL_ATTACHED_VOLUME)), now.plusHours(2)));
        reconciler.reconcile(orgId, connectionId, eval2, now.plusHours(2));
        assertEquals(CloudFindingStatus.RESOLVED, store.get(0).getStatus());
    }

    @Test
    void riskScoringPolicy_appliesExplicitMultipliersForP4AndP5() {
        RiskScoringPolicy policy = new RiskScoringPolicy();
        CloudFinding p4 = new CloudFinding();
        p4.setId(UUID.randomUUID());
        p4.setOrganizationId(orgId);
        p4.setCloudConnectionId(connectionId);
        p4.setResourceId(UUID.randomUUID());
        p4.setRuleId(UnusedNatGatewayRule.RULE_ID);
        p4.setFindingType(UnusedNatGatewayRule.FINDING_TYPE);
        p4.setSeverity(CloudFindingSeverity.MEDIUM);
        p4.setStatus(CloudFindingStatus.OPEN);
        p4.setTitle("Unused NAT");

        CloudFinding p5 = new CloudFinding();
        p5.setId(UUID.randomUUID());
        p5.setOrganizationId(orgId);
        p5.setCloudConnectionId(connectionId);
        p5.setResourceId(UUID.randomUUID());
        p5.setRuleId(UnencryptedAttachedEbsRule.RULE_ID);
        p5.setFindingType(UnencryptedAttachedEbsRule.FINDING_TYPE);
        p5.setSeverity(CloudFindingSeverity.MEDIUM);
        p5.setStatus(CloudFindingStatus.OPEN);
        p5.setTitle("Unencrypted EBS");

        CloudRiskScoreResponse response = policy.evaluate(
                orgId, connectionId, List.of(p4, p5), 0L, Map.of(connectionId, "Lab"), now);

        // P4: 15 * 0.9 = 13.5; P5: 15 * 0.95 = 14.25 -> total = 27.75 -> 100 * 27.75 / 77.75 = 36
        assertEquals(27.75, response.totalWeightedPoints());
        assertEquals(36, response.score());
    }

    private CloudConnection syncedConnection() {
        CloudConnection conn = new CloudConnection();
        conn.setId(connectionId);
        conn.setOrganizationId(orgId);
        conn.setConnectionName("AWS Lab");
        conn.setSyncStatus("SUCCESS");
        conn.setLastSuccessfulSyncAt(now.minusMinutes(5));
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

    private CloudResourceRelationship rel(CloudResource src, CloudResource dst, String type) {
        CloudResourceRelationship r = new CloudResourceRelationship();
        r.setId(UUID.randomUUID());
        r.setOrganizationId(orgId);
        r.setCloudConnectionId(connectionId);
        r.setSourceResourceId(src.getId());
        r.setTargetResourceId(dst.getId());
        r.setRelationshipType(type);
        return r;
    }

    @SuppressWarnings("unchecked")
    private CloudFindingRepository inMemoryRepo(List<CloudFinding> store) {
        return (CloudFindingRepository) Proxy.newProxyInstance(
                CloudFindingRepository.class.getClassLoader(),
                new Class<?>[]{CloudFindingRepository.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "findAllByOrganizationIdAndCloudConnectionIdAndStatusIn" -> {
                        List<CloudFindingStatus> statuses = (List<CloudFindingStatus>) args[2];
                        yield store.stream().filter(f -> statuses.contains(f.getStatus())).toList();
                    }
                    case "saveAll" -> {
                        List<CloudFinding> saved = new ArrayList<>();
                        for (CloudFinding f : (Iterable<CloudFinding>) args[0]) {
                            if (f.getId() == null) {
                                f.setId(UUID.randomUUID());
                            }
                            if (!store.contains(f)) {
                                store.add(f);
                            }
                            saved.add(f);
                        }
                        yield saved;
                    }
                    default -> throw new UnsupportedOperationException(method.getName());
                }
        );
    }
}
