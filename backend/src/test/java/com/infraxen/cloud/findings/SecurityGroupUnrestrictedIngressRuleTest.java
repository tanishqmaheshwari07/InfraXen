package com.infraxen.cloud.findings;

import com.infraxen.cloud.dto.CloudRiskScoreResponse;
import com.infraxen.cloud.entity.CloudConnection;
import com.infraxen.cloud.entity.CloudFinding;
import com.infraxen.cloud.entity.CloudFindingSeverity;
import com.infraxen.cloud.entity.CloudFindingStatus;
import com.infraxen.cloud.entity.CloudResource;
import com.infraxen.cloud.entity.CloudResourceRelationship;
import com.infraxen.cloud.findings.rules.NetworkPathAnalyzer;
import com.infraxen.cloud.findings.rules.SecurityGroupUnrestrictedIngressRule;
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
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SecurityGroupUnrestrictedIngressRuleTest {

    private UUID orgId;
    private UUID connectionId;
    private UUID otherConnectionId;
    private OffsetDateTime now;
    private SecurityGroupUnrestrictedIngressRule rule;

    @BeforeEach
    void setUp() {
        orgId = UUID.randomUUID();
        connectionId = UUID.randomUUID();
        otherConnectionId = UUID.randomUUID();
        now = OffsetDateTime.now();
        rule = new SecurityGroupUnrestrictedIngressRule(new NetworkPathAnalyzer());
    }

    @Test
    void unrestrictedIpv4AndIpv6_sensitiveOrAllTraffic_producesHighSeverity() {
        CloudConnection conn = syncedConnection();
        CloudResource ec2 = resource("EC2_INSTANCE", "i-priv", "running", "ACTIVE", Map.of("vpcId", "vpc-1"));
        CloudResource eni = resource("NETWORK_INTERFACE", "eni-1", "in-use", "ACTIVE", Map.of("vpcId", "vpc-1"));

        CloudResource sgSsh = resource("SECURITY_GROUP", "sg-ssh", "ACTIVE", "ACTIVE", Map.of(
                "vpcId", "vpc-1",
                "inboundRules", List.of(Map.of("ipProtocol", "tcp", "fromPort", 22, "toPort", 22, "cidrRanges", List.of("0.0.0.0/0")))
        ));
        CloudResource sgAllIpv6 = resource("SECURITY_GROUP", "sg-all-v6", "ACTIVE", "ACTIVE", Map.of(
                "vpcId", "vpc-1",
                "inboundRules", List.of(Map.of("ipProtocol", "-1", "ipv6Ranges", List.of("::/0")))
        ));

        FindingEvaluationContext ctx = new FindingEvaluationContext(
                conn,
                List.of(ec2, eni, sgSsh, sgAllIpv6),
                List.of(
                        rel(ec2, sgSsh, CloudResourceRelationshipReconciler.REL_USES_SECURITY_GROUP),
                        rel(eni, sgAllIpv6, CloudResourceRelationshipReconciler.REL_USES_SECURITY_GROUP)
                ),
                now
        );

        List<EvaluatedFinding> findings = rule.evaluate(ctx);
        assertEquals(2, findings.size());
        for (EvaluatedFinding f : findings) {
            assertEquals(SecurityGroupUnrestrictedIngressRule.RULE_ID, f.ruleId());
            assertEquals(SecurityGroupUnrestrictedIngressRule.FINDING_TYPE, f.findingType());
            assertEquals(CloudFindingSeverity.HIGH, f.severity());
            assertEquals("NONE", f.evidence().get("p1OverlapClassification"));
        }
    }

    @Test
    void unrestrictedNonSensitivePort_producesMediumSeverity() {
        CloudConnection conn = syncedConnection();
        CloudResource ec2 = resource("EC2_INSTANCE", "i-app", "running", "ACTIVE", Map.of("vpcId", "vpc-1"));
        CloudResource sgWeb = resource("SECURITY_GROUP", "sg-web", "ACTIVE", "ACTIVE", Map.of(
                "vpcId", "vpc-1",
                "inboundRules", List.of(Map.of("ipProtocol", "tcp", "fromPort", 443, "toPort", 443, "cidrRanges", List.of("0.0.0.0/0")))
        ));

        FindingEvaluationContext ctx = new FindingEvaluationContext(
                conn,
                List.of(ec2, sgWeb),
                List.of(rel(ec2, sgWeb, CloudResourceRelationshipReconciler.REL_USES_SECURITY_GROUP)),
                now
        );

        List<EvaluatedFinding> findings = rule.evaluate(ctx);
        assertEquals(1, findings.size());
        assertEquals(CloudFindingSeverity.MEDIUM, findings.get(0).severity());
        assertEquals(List.of("i-app"), findings.get(0).evidence().get("uncoveredWorkloadIds"));
    }

    @Test
    void restrictiveInactiveUnusedOrInactiveEndpoint_producesNoFinding() {
        CloudConnection conn = syncedConnection();
        CloudResource activeEc2 = resource("EC2_INSTANCE", "i-active", "running", "ACTIVE", Map.of());
        CloudResource deletedEc2 = resource("EC2_INSTANCE", "i-deleted", "terminated", "DELETED", Map.of());

        CloudResource restrictiveSg = resource("SECURITY_GROUP", "sg-restrictive", "ACTIVE", "ACTIVE", Map.of(
                "inboundRules", List.of(Map.of("ipProtocol", "tcp", "fromPort", 22, "toPort", 22, "cidrRanges", List.of("10.0.0.0/8")))
        ));
        CloudResource inactiveSg = resource("SECURITY_GROUP", "sg-stale", "ACTIVE", "STALE", Map.of(
                "inboundRules", List.of(Map.of("ipProtocol", "-1", "cidrRanges", List.of("0.0.0.0/0")))
        ));
        CloudResource unusedSg = resource("SECURITY_GROUP", "sg-unused", "ACTIVE", "ACTIVE", Map.of(
                "inboundRules", List.of(Map.of("ipProtocol", "-1", "cidrRanges", List.of("0.0.0.0/0")))
        ));
        CloudResource deletedEndpointSg = resource("SECURITY_GROUP", "sg-deleted-endpoint", "ACTIVE", "ACTIVE", Map.of(
                "inboundRules", List.of(Map.of("ipProtocol", "-1", "cidrRanges", List.of("0.0.0.0/0")))
        ));

        FindingEvaluationContext ctx = new FindingEvaluationContext(
                conn,
                List.of(activeEc2, deletedEc2, restrictiveSg, inactiveSg, unusedSg, deletedEndpointSg),
                List.of(
                        rel(activeEc2, restrictiveSg, CloudResourceRelationshipReconciler.REL_USES_SECURITY_GROUP),
                        rel(activeEc2, inactiveSg, CloudResourceRelationshipReconciler.REL_USES_SECURITY_GROUP),
                        rel(deletedEc2, deletedEndpointSg, CloudResourceRelationshipReconciler.REL_USES_SECURITY_GROUP)
                ),
                now
        );

        assertTrue(rule.evaluate(ctx).isEmpty());
    }

    @Test
    void p1OverlapSuppression_andMixedExposedPlusUncoveredWorkloads() {
        CloudConnection conn = syncedConnection();
        CloudResource vpc = resource("VPC", "vpc-1", "available", "ACTIVE", Map.of());
        CloudResource subnet = resource("SUBNET", "subnet-pub", "available", "ACTIVE", Map.of("vpcId", "vpc-1"));
        CloudResource igw = resource("INTERNET_GATEWAY", "igw-1", "available", "ACTIVE", Map.of("attachedVpcIds", List.of("vpc-1")));
        CloudResource rt = resource("ROUTE_TABLE", "rtb-pub", "ACTIVE", "ACTIVE", Map.of(
                "vpcId", "vpc-1",
                "main", true,
                "routes", List.of(Map.of("destinationCidrBlock", "0.0.0.0/0", "gatewayId", "igw-1", "state", "active"))
        ));
        CloudResource sg = resource("SECURITY_GROUP", "sg-open", "ACTIVE", "ACTIVE", Map.of(
                "vpcId", "vpc-1",
                "inboundRules", List.of(Map.of("ipProtocol", "tcp", "fromPort", 22, "toPort", 22, "cidrRanges", List.of("0.0.0.0/0")))
        ));
        CloudResource p1ExposedEc2 = resource("EC2_INSTANCE", "i-exposed", "running", "ACTIVE", Map.of(
                "vpcId", "vpc-1",
                "subnetId", "subnet-pub",
                "publicIp", "203.0.113.10"
        ));

        List<CloudResourceRelationship> baseRels = List.of(
                rel(p1ExposedEc2, vpc, CloudResourceRelationshipReconciler.REL_RUNS_IN_VPC),
                rel(p1ExposedEc2, subnet, CloudResourceRelationshipReconciler.REL_LOCATED_IN_SUBNET),
                rel(p1ExposedEc2, sg, CloudResourceRelationshipReconciler.REL_USES_SECURITY_GROUP),
                rel(subnet, vpc, CloudResourceRelationshipReconciler.REL_BELONGS_TO_VPC),
                rel(rt, vpc, CloudResourceRelationshipReconciler.REL_BELONGS_TO_VPC),
                rel(rt, igw, CloudResourceRelationshipReconciler.REL_ROUTES_TO_GATEWAY),
                rel(igw, vpc, CloudResourceRelationshipReconciler.REL_ATTACHED_TO_VPC)
        );

        // Case 1: Only P1-exposed EC2 uses SG -> P2 is suppressed
        FindingEvaluationContext suppressedCtx = new FindingEvaluationContext(
                conn, List.of(vpc, subnet, igw, rt, sg, p1ExposedEc2), baseRels, now);
        assertTrue(rule.evaluate(suppressedCtx).isEmpty(), "P2 must be suppressed when all workloads are P1-covered");

        // Case 2: Mixed workloads (P1-exposed EC2 + private EC2 + ENI) -> P2 emits with partial overlap
        CloudResource privateEc2 = resource("EC2_INSTANCE", "i-private", "running", "ACTIVE", Map.of("vpcId", "vpc-1"));
        CloudResource eni = resource("NETWORK_INTERFACE", "eni-private", "in-use", "ACTIVE", Map.of("vpcId", "vpc-1"));
        List<CloudResourceRelationship> mixedRels = new ArrayList<>(baseRels);
        mixedRels.add(rel(privateEc2, sg, CloudResourceRelationshipReconciler.REL_USES_SECURITY_GROUP));
        mixedRels.add(rel(eni, sg, CloudResourceRelationshipReconciler.REL_USES_SECURITY_GROUP));

        FindingEvaluationContext mixedCtx = new FindingEvaluationContext(
                conn, List.of(vpc, subnet, igw, rt, sg, p1ExposedEc2, privateEc2, eni), mixedRels, now);
        List<EvaluatedFinding> findings = rule.evaluate(mixedCtx);
        assertEquals(1, findings.size());
        EvaluatedFinding f = findings.get(0);
        assertEquals("PARTIAL_OVERLAP_UNCOVERED_WORKLOADS", f.evidence().get("p1OverlapClassification"));
        assertEquals(List.of("i-exposed"), f.evidence().get("p1CoveredWorkloadIds"));
        assertEquals(List.of("i-private", "eni-private"), f.evidence().get("uncoveredWorkloadIds"));
    }

    @Test
    void eniAttachedToP1ExposedEc2_suppressesP2WhenNoUncoveredWorkloadsRemain_andIsolatesCrossConnection() {
        CloudConnection conn = syncedConnection();
        CloudResource vpc = resource("VPC", "vpc-1", "available", "ACTIVE", Map.of());
        CloudResource subnet = resource("SUBNET", "subnet-pub", "available", "ACTIVE", Map.of("vpcId", "vpc-1"));
        CloudResource igw = resource("INTERNET_GATEWAY", "igw-1", "available", "ACTIVE", Map.of("attachedVpcIds", List.of("vpc-1")));
        CloudResource rt = resource("ROUTE_TABLE", "rtb-pub", "ACTIVE", "ACTIVE", Map.of(
                "vpcId", "vpc-1",
                "main", true,
                "routes", List.of(Map.of("destinationCidrBlock", "0.0.0.0/0", "gatewayId", "igw-1", "state", "active"))
        ));
        CloudResource sg = resource("SECURITY_GROUP", "sg-shared", "ACTIVE", "ACTIVE", Map.of(
                "vpcId", "vpc-1",
                "inboundRules", List.of(Map.of("ipProtocol", "tcp", "fromPort", 22, "toPort", 22, "cidrRanges", List.of("0.0.0.0/0")))
        ));
        CloudResource p1Ec2 = resource("EC2_INSTANCE", "i-exposed", "running", "ACTIVE", Map.of(
                "vpcId", "vpc-1", "subnetId", "subnet-pub", "publicIp", "203.0.113.10"));
        CloudResource primaryEni = resource("NETWORK_INTERFACE", "eni-primary", "in-use", "ACTIVE", Map.of(
                "vpcId", "vpc-1", "attachedInstanceId", "i-exposed"));

        List<CloudResourceRelationship> baseRels = List.of(
                rel(p1Ec2, vpc, CloudResourceRelationshipReconciler.REL_RUNS_IN_VPC),
                rel(p1Ec2, subnet, CloudResourceRelationshipReconciler.REL_LOCATED_IN_SUBNET),
                rel(p1Ec2, sg, CloudResourceRelationshipReconciler.REL_USES_SECURITY_GROUP),
                rel(primaryEni, p1Ec2, CloudResourceRelationshipReconciler.REL_ATTACHED_TO_INSTANCE),
                rel(primaryEni, sg, CloudResourceRelationshipReconciler.REL_USES_SECURITY_GROUP),
                rel(subnet, vpc, CloudResourceRelationshipReconciler.REL_BELONGS_TO_VPC),
                rel(rt, vpc, CloudResourceRelationshipReconciler.REL_BELONGS_TO_VPC),
                rel(rt, igw, CloudResourceRelationshipReconciler.REL_ROUTES_TO_GATEWAY),
                rel(igw, vpc, CloudResourceRelationshipReconciler.REL_ATTACHED_TO_VPC)
        );

        // 1. P1 EC2 + its primary ENI both on SG -> fully P1-covered, P2 suppressed
        FindingEvaluationContext suppressedCtx = new FindingEvaluationContext(
                conn, List.of(vpc, subnet, igw, rt, sg, p1Ec2, primaryEni), baseRels, now);
        assertTrue(rule.evaluate(suppressedCtx).isEmpty());

        // 2. Add unattached ENI -> P2 emits partial overlap with only eni-unattached uncovered
        CloudResource unattachedEni = resource("NETWORK_INTERFACE", "eni-unattached", "available", "ACTIVE", Map.of("vpcId", "vpc-1"));
        List<CloudResourceRelationship> mixedRels = new ArrayList<>(baseRels);
        mixedRels.add(rel(unattachedEni, sg, CloudResourceRelationshipReconciler.REL_USES_SECURITY_GROUP));
        FindingEvaluationContext mixedCtx = new FindingEvaluationContext(
                conn, List.of(vpc, subnet, igw, rt, sg, p1Ec2, primaryEni, unattachedEni), mixedRels, now);
        List<EvaluatedFinding> mixedFindings = rule.evaluate(mixedCtx);
        assertEquals(1, mixedFindings.size());
        assertEquals("PARTIAL_OVERLAP_UNCOVERED_WORKLOADS", mixedFindings.get(0).evidence().get("p1OverlapClassification"));
        assertEquals(List.of("eni-unattached"), mixedFindings.get(0).evidence().get("uncoveredWorkloadIds"));
        assertEquals(List.of("i-exposed", "eni-primary"), mixedFindings.get(0).evidence().get("p1CoveredWorkloadIds"));

        // 3. ENI attached to foreign-connection EC2 -> conservative uncovered
        CloudResource foreignEc2 = resource("EC2_INSTANCE", "i-foreign", "running", "ACTIVE", Map.of("publicIp", "203.0.113.99"));
        foreignEc2.setCloudConnectionId(otherConnectionId);
        CloudResource eniToForeign = resource("NETWORK_INTERFACE", "eni-foreign-att", "in-use", "ACTIVE", Map.of());
        FindingEvaluationContext crossCtx = new FindingEvaluationContext(
                conn,
                List.of(sg, foreignEc2, eniToForeign),
                List.of(
                        rel(eniToForeign, foreignEc2, CloudResourceRelationshipReconciler.REL_ATTACHED_TO_INSTANCE),
                        rel(eniToForeign, sg, CloudResourceRelationshipReconciler.REL_USES_SECURITY_GROUP)
                ),
                now
        );
        List<EvaluatedFinding> crossFindings = rule.evaluate(crossCtx);
        assertEquals(1, crossFindings.size());
        assertEquals(List.of("eni-foreign-att"), crossFindings.get(0).evidence().get("uncoveredWorkloadIds"));
    }

    @Test
    void crossConnectionIsolation_ignoresForeignConnectionWorkloads() {
        CloudConnection conn = syncedConnection();
        CloudResource foreignEc2 = resource("EC2_INSTANCE", "i-foreign", "running", "ACTIVE", Map.of());
        foreignEc2.setCloudConnectionId(otherConnectionId);
        CloudResource sg = resource("SECURITY_GROUP", "sg-local", "ACTIVE", "ACTIVE", Map.of(
                "inboundRules", List.of(Map.of("ipProtocol", "-1", "cidrRanges", List.of("0.0.0.0/0")))
        ));

        FindingEvaluationContext ctx = new FindingEvaluationContext(
                conn,
                List.of(foreignEc2, sg),
                List.of(rel(foreignEc2, sg, CloudResourceRelationshipReconciler.REL_USES_SECURITY_GROUP)),
                now
        );
        assertTrue(rule.evaluate(ctx).isEmpty());
    }

    @Test
    void lifecycleAndRiskScoringIntegration() {
        List<CloudFinding> store = new ArrayList<>();
        CloudFindingRepository repo = inMemoryRepo(store);
        CloudFindingsReconciler reconciler = new CloudFindingsReconciler(repo);

        CloudConnection conn = syncedConnection();
        CloudResource ec2 = resource("EC2_INSTANCE", "i-priv", "running", "ACTIVE", Map.of());
        CloudResource sg = resource("SECURITY_GROUP", "sg-open", "ACTIVE", "ACTIVE", Map.of(
                "inboundRules", List.of(Map.of("ipProtocol", "tcp", "fromPort", 3306, "toPort", 3306, "cidrRanges", List.of("0.0.0.0/0")))
        ));

        List<EvaluatedFinding> eval1 = rule.evaluate(new FindingEvaluationContext(
                conn, List.of(ec2, sg), List.of(rel(ec2, sg, CloudResourceRelationshipReconciler.REL_USES_SECURITY_GROUP)), now));
        reconciler.reconcile(orgId, connectionId, eval1, now);
        assertEquals(1, store.size());
        assertEquals(CloudFindingStatus.OPEN, store.get(0).getStatus());

        // RiskScoringPolicy multiplier 0.85 * HIGH(35) = 29.75 -> 100 * 29.75 / 79.75 = 37
        RiskScoringPolicy policy = new RiskScoringPolicy();
        CloudRiskScoreResponse scoreResponse = policy.evaluate(
                orgId, connectionId, store, 0L, Map.of(connectionId, "Lab"), now);
        assertEquals(29.75, scoreResponse.totalWeightedPoints());
        assertEquals(37, scoreResponse.score());

        // Acknowledge & recur
        store.get(0).setStatus(CloudFindingStatus.ACKNOWLEDGED);
        reconciler.reconcile(orgId, connectionId, eval1, now.plusHours(1));
        assertEquals(CloudFindingStatus.ACKNOWLEDGED, store.get(0).getStatus());

        // Restrict SG -> auto-resolve
        CloudResource sgFixed = resource("SECURITY_GROUP", "sg-open", "ACTIVE", "ACTIVE", Map.of(
                "inboundRules", List.of(Map.of("ipProtocol", "tcp", "fromPort", 3306, "toPort", 3306, "cidrRanges", List.of("10.0.0.0/8")))
        ));
        sgFixed.setId(sg.getId());
        List<EvaluatedFinding> evalFixed = rule.evaluate(new FindingEvaluationContext(
                conn, List.of(ec2, sgFixed), List.of(rel(ec2, sgFixed, CloudResourceRelationshipReconciler.REL_USES_SECURITY_GROUP)), now.plusHours(2)));
        reconciler.reconcile(orgId, connectionId, evalFixed, now.plusHours(2));
        assertEquals(CloudFindingStatus.RESOLVED, store.get(0).getStatus());
        assertNotNull(store.get(0).getResolvedAt());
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
