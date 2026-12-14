package com.infraxen.cloud.findings;

import com.infraxen.cloud.dto.CloudRiskScoreResponse;
import com.infraxen.cloud.entity.CloudConnection;
import com.infraxen.cloud.entity.CloudFinding;
import com.infraxen.cloud.entity.CloudFindingSeverity;
import com.infraxen.cloud.entity.CloudFindingStatus;
import com.infraxen.cloud.entity.CloudResource;
import com.infraxen.cloud.entity.CloudResourceRelationship;
import com.infraxen.cloud.findings.rules.Ec2PublicExposurePathRule;
import com.infraxen.cloud.findings.rules.Ec2PublicIpWithoutIgwPathRule;
import com.infraxen.cloud.findings.rules.NetworkPathAnalyzer;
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

class Ec2PublicExposureDetectionTest {

    private UUID orgId;
    private UUID connectionId;
    private UUID otherConnectionId;
    private OffsetDateTime now;
    private NetworkPathAnalyzer analyzer;
    private Ec2PublicExposurePathRule exposureRule;
    private Ec2PublicIpWithoutIgwPathRule noIgwRule;

    @BeforeEach
    void setUp() {
        orgId = UUID.randomUUID();
        connectionId = UUID.randomUUID();
        otherConnectionId = UUID.randomUUID();
        now = OffsetDateTime.now();
        analyzer = new NetworkPathAnalyzer();
        exposureRule = new Ec2PublicExposurePathRule(analyzer);
        noIgwRule = new Ec2PublicIpWithoutIgwPathRule(analyzer);
    }

    @Test
    void explicitRouteTable_unrestrictedSensitivePort_triggersCriticalP1AndNotP3() {
        CloudConnection conn = syncedConnection();
        TopologyFixture fx = baseTopology("203.0.113.10", "running", "ACTIVE", true, false,
                List.of(Map.of(
                        "ipProtocol", "tcp",
                        "fromPort", 22,
                        "toPort", 22,
                        "cidrRanges", List.of("0.0.0.0/0"),
                        "ipv6Ranges", List.of()
                )));

        FindingEvaluationContext ctx = new FindingEvaluationContext(conn, fx.resources, fx.relationships, now);
        List<EvaluatedFinding> p1 = exposureRule.evaluate(ctx);
        List<EvaluatedFinding> p3 = noIgwRule.evaluate(ctx);

        assertEquals(1, p1.size());
        assertTrue(p3.isEmpty(), "P1 and P3 must be mutually exclusive");

        EvaluatedFinding f = p1.get(0);
        assertEquals(Ec2PublicExposurePathRule.RULE_ID, f.ruleId());
        assertEquals(Ec2PublicExposurePathRule.FINDING_TYPE, f.findingType());
        assertEquals(CloudFindingSeverity.CRITICAL, f.severity());
        assertEquals(fx.ec2.getId(), f.resourceId());
        assertEquals("203.0.113.10", f.evidence().get("publicIp"));
        assertEquals("subnet-pub", f.evidence().get("subnetId"));
        assertEquals("rtb-pub", f.evidence().get("routeTableId"));
        assertEquals("EXPLICIT", f.evidence().get("routeTableAssociationType"));
        assertEquals("igw-001", f.evidence().get("internetGatewayId"));
        assertEquals("0.0.0.0/0", f.evidence().get("defaultRouteCidr"));
    }

    @Test
    void vpcMainFallback_nonSensitivePort_triggersHighP1() {
        CloudConnection conn = syncedConnection();
        TopologyFixture fx = baseTopology("203.0.113.11", "running", "ACTIVE", false, true,
                List.of(Map.of(
                        "ipProtocol", "tcp",
                        "fromPort", 443,
                        "toPort", 443,
                        "cidrRanges", List.of("0.0.0.0/0"),
                        "ipv6Ranges", List.of()
                )));

        FindingEvaluationContext ctx = new FindingEvaluationContext(conn, fx.resources, fx.relationships, now);
        List<EvaluatedFinding> p1 = exposureRule.evaluate(ctx);
        assertEquals(1, p1.size());
        assertEquals(CloudFindingSeverity.HIGH, p1.get(0).severity());
        assertEquals("VPC_MAIN", p1.get(0).evidence().get("routeTableAssociationType"));
    }

    @Test
    void allTrafficProtocolAndIpv6DefaultRoute_triggersCriticalP1() {
        CloudConnection conn = syncedConnection();
        CloudResource vpc = resource("VPC", "vpc-1", "available", "ACTIVE", Map.of());
        CloudResource subnet = resource("SUBNET", "subnet-1", "available", "ACTIVE", Map.of("vpcId", "vpc-1"));
        CloudResource igw = resource("INTERNET_GATEWAY", "igw-1", "available", "ACTIVE", Map.of("attachedVpcIds", List.of("vpc-1")));
        CloudResource rt = resource("ROUTE_TABLE", "rtb-1", "ACTIVE", "ACTIVE", Map.of(
                "vpcId", "vpc-1",
                "main", false,
                "routes", List.of(Map.of(
                        "destinationCidrBlock", "",
                        "destinationIpv6CidrBlock", "::/0",
                        "gatewayId", "igw-1",
                        "state", "active"
                ))
        ));
        CloudResource sg = resource("SECURITY_GROUP", "sg-all", "ACTIVE", "ACTIVE", Map.of(
                "vpcId", "vpc-1",
                "inboundRules", List.of(Map.of(
                        "ipProtocol", "-1",
                        "cidrRanges", List.of(),
                        "ipv6Ranges", List.of("::/0")
                ))
        ));
        CloudResource ec2 = resource("EC2_INSTANCE", "i-ipv6", "running", "ACTIVE", Map.of(
                "vpcId", "vpc-1",
                "subnetId", "subnet-1",
                "publicIp", "203.0.113.20"
        ));

        List<CloudResourceRelationship> rels = List.of(
                rel(ec2, vpc, CloudResourceRelationshipReconciler.REL_RUNS_IN_VPC),
                rel(ec2, subnet, CloudResourceRelationshipReconciler.REL_LOCATED_IN_SUBNET),
                rel(ec2, sg, CloudResourceRelationshipReconciler.REL_USES_SECURITY_GROUP),
                rel(subnet, vpc, CloudResourceRelationshipReconciler.REL_BELONGS_TO_VPC),
                rel(rt, vpc, CloudResourceRelationshipReconciler.REL_BELONGS_TO_VPC),
                rel(rt, subnet, CloudResourceRelationshipReconciler.REL_ASSOCIATED_WITH_SUBNET),
                rel(rt, igw, CloudResourceRelationshipReconciler.REL_ROUTES_TO_GATEWAY),
                rel(igw, vpc, CloudResourceRelationshipReconciler.REL_ATTACHED_TO_VPC)
        );

        FindingEvaluationContext ctx = new FindingEvaluationContext(conn, List.of(vpc, subnet, igw, rt, sg, ec2), rels, now);
        List<EvaluatedFinding> p1 = exposureRule.evaluate(ctx);
        assertEquals(1, p1.size());
        assertEquals(CloudFindingSeverity.CRITICAL, p1.get(0).severity());
        assertEquals("::/0", p1.get(0).evidence().get("defaultRouteCidr"));
    }

    @Test
    void numericTcpUdpProtocolsWithNullPorts_areCritical_whileUnknownNumericProtocolIsHigh() {
        CloudConnection conn = syncedConnection();
        TopologyFixture tcp6 = baseTopology("203.0.113.80", "running", "ACTIVE", true, false,
                List.of(Map.of("ipProtocol", "6", "cidrRanges", List.of("0.0.0.0/0"))));
        List<EvaluatedFinding> tcp6Findings = exposureRule.evaluate(
                new FindingEvaluationContext(conn, tcp6.resources, tcp6.relationships, now));
        assertEquals(1, tcp6Findings.size());
        assertEquals(CloudFindingSeverity.CRITICAL, tcp6Findings.get(0).severity());

        TopologyFixture udp17 = baseTopology("203.0.113.81", "running", "ACTIVE", true, false,
                List.of(Map.of("ipProtocol", "17", "cidrRanges", List.of("0.0.0.0/0"))));
        List<EvaluatedFinding> udp17Findings = exposureRule.evaluate(
                new FindingEvaluationContext(conn, udp17.resources, udp17.relationships, now));
        assertEquals(1, udp17Findings.size());
        assertEquals(CloudFindingSeverity.CRITICAL, udp17Findings.get(0).severity());

        TopologyFixture gre47 = baseTopology("203.0.113.82", "running", "ACTIVE", true, false,
                List.of(Map.of("ipProtocol", "47", "cidrRanges", List.of("0.0.0.0/0"))));
        List<EvaluatedFinding> gre47Findings = exposureRule.evaluate(
                new FindingEvaluationContext(conn, gre47.resources, gre47.relationships, now));
        assertEquals(1, gre47Findings.size());
        assertEquals(CloudFindingSeverity.HIGH, gre47Findings.get(0).severity());
        assertEquals(false, gre47Findings.get(0).evidence().get("sensitiveOrAllTrafficExposed"));
    }

    @Test
    void stoppedOrNoPublicIpInstances_areIgnoredByBothP1AndP3() {
        CloudConnection conn = syncedConnection();
        TopologyFixture stopped = baseTopology("203.0.113.10", "stopped", "ACTIVE", true, false,
                List.of(Map.of("ipProtocol", "-1", "cidrRanges", List.of("0.0.0.0/0"))));
        TopologyFixture privateOnly = baseTopology("", "running", "ACTIVE", true, false,
                List.of(Map.of("ipProtocol", "-1", "cidrRanges", List.of("0.0.0.0/0"))));

        List<CloudResource> all = new ArrayList<>();
        all.addAll(stopped.resources);
        all.addAll(privateOnly.resources);
        List<CloudResourceRelationship> rels = new ArrayList<>();
        rels.addAll(stopped.relationships);
        rels.addAll(privateOnly.relationships);

        FindingEvaluationContext ctx = new FindingEvaluationContext(conn, all, rels, now);
        assertTrue(exposureRule.evaluate(ctx).isEmpty());
        assertTrue(noIgwRule.evaluate(ctx).isEmpty());
    }

    @Test
    void restrictiveSecurityGroupAndMultipleSecurityGroups_behaveAccurately() {
        CloudConnection conn = syncedConnection();
        TopologyFixture restricted = baseTopology("203.0.113.30", "running", "ACTIVE", true, false,
                List.of(Map.of("ipProtocol", "tcp", "fromPort", 443, "toPort", 443, "cidrRanges", List.of("10.0.0.0/8"))));

        FindingEvaluationContext restrictedCtx = new FindingEvaluationContext(conn, restricted.resources, restricted.relationships, now);
        assertTrue(exposureRule.evaluate(restrictedCtx).isEmpty());
        assertTrue(noIgwRule.evaluate(restrictedCtx).isEmpty(), "Restrictive SG with valid IGW path must not emit P3");

        // Multiple SGs: one restrictive, one permissive (port 5432)
        CloudResource extraSg = resource("SECURITY_GROUP", "sg-db", "ACTIVE", "ACTIVE", Map.of(
                "vpcId", "vpc-001",
                "inboundRules", List.of(Map.of("ipProtocol", "tcp", "fromPort", 5432, "toPort", 5432, "cidrRanges", List.of("0.0.0.0/0")))
        ));
        List<CloudResource> multiRes = new ArrayList<>(restricted.resources);
        multiRes.add(extraSg);
        List<CloudResourceRelationship> multiRels = new ArrayList<>(restricted.relationships);
        multiRels.add(rel(restricted.ec2, extraSg, CloudResourceRelationshipReconciler.REL_USES_SECURITY_GROUP));

        FindingEvaluationContext multiCtx = new FindingEvaluationContext(conn, multiRes, multiRels, now);
        List<EvaluatedFinding> p1 = exposureRule.evaluate(multiCtx);
        assertEquals(1, p1.size());
        assertEquals(CloudFindingSeverity.CRITICAL, p1.get(0).severity());
        assertEquals(List.of("sg-db"), p1.get(0).evidence().get("exposedSecurityGroupIds"));
    }

    @Test
    void completeNetworkContextWithNoIgwDefaultRoute_producesLowP3NotP1() {
        CloudConnection conn = syncedConnection();
        CloudResource vpc = resource("VPC", "vpc-priv", "available", "ACTIVE", Map.of());
        CloudResource subnet = resource("SUBNET", "subnet-priv", "available", "ACTIVE", Map.of("vpcId", "vpc-priv"));
        CloudResource nat = resource("NAT_GATEWAY", "nat-1", "available", "ACTIVE", Map.of("vpcId", "vpc-priv"));
        CloudResource rt = resource("ROUTE_TABLE", "rtb-priv", "ACTIVE", "ACTIVE", Map.of(
                "vpcId", "vpc-priv",
                "main", false,
                "routes", List.of(Map.of(
                        "destinationCidrBlock", "0.0.0.0/0",
                        "natGatewayId", "nat-1",
                        "state", "active"
                ))
        ));
        CloudResource ec2 = resource("EC2_INSTANCE", "i-priv", "running", "ACTIVE", Map.of(
                "vpcId", "vpc-priv",
                "subnetId", "subnet-priv",
                "publicIp", "203.0.113.40"
        ));

        List<CloudResourceRelationship> rels = List.of(
                rel(ec2, subnet, CloudResourceRelationshipReconciler.REL_LOCATED_IN_SUBNET),
                rel(subnet, vpc, CloudResourceRelationshipReconciler.REL_BELONGS_TO_VPC),
                rel(rt, vpc, CloudResourceRelationshipReconciler.REL_BELONGS_TO_VPC),
                rel(rt, subnet, CloudResourceRelationshipReconciler.REL_ASSOCIATED_WITH_SUBNET),
                rel(rt, nat, CloudResourceRelationshipReconciler.REL_ROUTES_TO_NAT_GATEWAY)
        );

        FindingEvaluationContext ctx = new FindingEvaluationContext(conn, List.of(vpc, subnet, nat, rt, ec2), rels, now);
        assertTrue(exposureRule.evaluate(ctx).isEmpty());
        List<EvaluatedFinding> p3 = noIgwRule.evaluate(ctx);
        assertEquals(1, p3.size());
        assertEquals(CloudFindingSeverity.LOW, p3.get(0).severity());
        assertEquals(NetworkPathAnalyzer.CONTEXT_NO_IGW_DEFAULT_ROUTE, p3.get(0).evidence().get("contextStatus"));
    }

    @Test
    void missingSubnetOrRouteTableOrDetachedBlackholeIgw_producesInfoIncompleteTopology() {
        CloudConnection conn = syncedConnection();

        // 1. Missing subnet
        CloudResource ec2NoSubnet = resource("EC2_INSTANCE", "i-nosubnet", "running", "ACTIVE", Map.of("publicIp", "203.0.113.50"));
        FindingEvaluationContext noSubnetCtx = new FindingEvaluationContext(conn, List.of(ec2NoSubnet), List.of(), now);
        assertTrue(exposureRule.evaluate(noSubnetCtx).isEmpty());
        List<EvaluatedFinding> p3NoSubnet = noIgwRule.evaluate(noSubnetCtx);
        assertEquals(1, p3NoSubnet.size());
        assertEquals(CloudFindingSeverity.INFO, p3NoSubnet.get(0).severity());
        assertEquals(NetworkPathAnalyzer.CONTEXT_INCOMPLETE_TOPOLOGY, p3NoSubnet.get(0).evidence().get("contextStatus"));

        // 2. Detached IGW
        CloudResource vpc = resource("VPC", "vpc-d", "available", "ACTIVE", Map.of());
        CloudResource subnet = resource("SUBNET", "subnet-d", "available", "ACTIVE", Map.of("vpcId", "vpc-d"));
        CloudResource detachedIgw = resource("INTERNET_GATEWAY", "igw-detached", "DETACHED", "ACTIVE", Map.of("attachedVpcIds", List.of()));
        CloudResource rt = resource("ROUTE_TABLE", "rtb-d", "ACTIVE", "ACTIVE", Map.of(
                "vpcId", "vpc-d",
                "main", true,
                "routes", List.of(Map.of("destinationCidrBlock", "0.0.0.0/0", "gatewayId", "igw-detached", "state", "active"))
        ));
        CloudResource ec2Detached = resource("EC2_INSTANCE", "i-detached", "running", "ACTIVE", Map.of(
                "vpcId", "vpc-d",
                "subnetId", "subnet-d",
                "publicIp", "203.0.113.51"
        ));
        List<CloudResourceRelationship> rels = List.of(
                rel(ec2Detached, subnet, CloudResourceRelationshipReconciler.REL_LOCATED_IN_SUBNET),
                rel(subnet, vpc, CloudResourceRelationshipReconciler.REL_BELONGS_TO_VPC),
                rel(rt, vpc, CloudResourceRelationshipReconciler.REL_BELONGS_TO_VPC),
                rel(rt, detachedIgw, CloudResourceRelationshipReconciler.REL_ROUTES_TO_GATEWAY)
        );
        FindingEvaluationContext detachedCtx = new FindingEvaluationContext(
                conn, List.of(vpc, subnet, detachedIgw, rt, ec2Detached), rels, now);
        assertTrue(exposureRule.evaluate(detachedCtx).isEmpty());
        List<EvaluatedFinding> p3Detached = noIgwRule.evaluate(detachedCtx);
        assertEquals(1, p3Detached.size());
        assertEquals(CloudFindingSeverity.INFO, p3Detached.get(0).severity());
        assertEquals(true, p3Detached.get(0).evidence().get("hasUnverifiedIgwRouteReference"));
    }

    @Test
    void tenantAndConnectionIsolation_preventsCrossConnectionResolution() {
        CloudConnection conn = syncedConnection();
        TopologyFixture fx = baseTopology("203.0.113.60", "running", "ACTIVE", true, false,
                List.of(Map.of("ipProtocol", "-1", "cidrRanges", List.of("0.0.0.0/0"))));
        // Move IGW to another connection
        fx.igw.setCloudConnectionId(otherConnectionId);

        FindingEvaluationContext ctx = new FindingEvaluationContext(conn, fx.resources, fx.relationships, now);
        assertTrue(exposureRule.evaluate(ctx).isEmpty());
        List<EvaluatedFinding> p3 = noIgwRule.evaluate(ctx);
        assertEquals(1, p3.size());
        assertEquals(CloudFindingSeverity.INFO, p3.get(0).severity());
    }

    @Test
    void lifecycleRecurrence_preservesAcknowledged_andAutoResolvesWhenSgFixed() {
        List<CloudFinding> store = new ArrayList<>();
        CloudFindingRepository repo = inMemoryRepo(store);
        CloudFindingsReconciler reconciler = new CloudFindingsReconciler(repo);

        CloudConnection conn = syncedConnection();
        TopologyFixture exposed = baseTopology("203.0.113.70", "running", "ACTIVE", true, false,
                List.of(Map.of("ipProtocol", "tcp", "fromPort", 22, "toPort", 22, "cidrRanges", List.of("0.0.0.0/0"))));

        List<EvaluatedFinding> firstEval = exposureRule.evaluate(
                new FindingEvaluationContext(conn, exposed.resources, exposed.relationships, now));
        reconciler.reconcile(orgId, connectionId, firstEval, now);
        assertEquals(1, store.size());
        assertEquals(CloudFindingStatus.OPEN, store.get(0).getStatus());

        // User acknowledges finding
        store.get(0).setStatus(CloudFindingStatus.ACKNOWLEDGED);

        // Recurrence preserves ACKNOWLEDGED and firstDetectedAt
        OffsetDateTime secondRun = now.plusHours(1);
        reconciler.reconcile(orgId, connectionId, firstEval, secondRun);
        assertEquals(1, store.size());
        assertEquals(CloudFindingStatus.ACKNOWLEDGED, store.get(0).getStatus());
        assertEquals(now, store.get(0).getFirstDetectedAt());
        assertEquals(secondRun, store.get(0).getLastDetectedAt());

        // Restrict SG -> finding auto-resolves
        TopologyFixture fixed = baseTopology("203.0.113.70", "running", "ACTIVE", true, false,
                List.of(Map.of("ipProtocol", "tcp", "fromPort", 22, "toPort", 22, "cidrRanges", List.of("10.0.0.0/8"))));
        List<EvaluatedFinding> fixedEval = exposureRule.evaluate(
                new FindingEvaluationContext(conn, fixed.resources, fixed.relationships, now.plusHours(2)));
        reconciler.reconcile(orgId, connectionId, fixedEval, now.plusHours(2));
        assertEquals(CloudFindingStatus.RESOLVED, store.get(0).getStatus());
        assertNotNull(store.get(0).getResolvedAt());
    }

    @Test
    void riskScoringPolicy_appliesExplicitMultipliersForNewRules() {
        RiskScoringPolicy policy = new RiskScoringPolicy();
        CloudFinding p1 = new CloudFinding();
        p1.setId(UUID.randomUUID());
        p1.setOrganizationId(orgId);
        p1.setCloudConnectionId(connectionId);
        p1.setResourceId(UUID.randomUUID());
        p1.setRuleId(Ec2PublicExposurePathRule.RULE_ID);
        p1.setFindingType(Ec2PublicExposurePathRule.FINDING_TYPE);
        p1.setSeverity(CloudFindingSeverity.CRITICAL);
        p1.setStatus(CloudFindingStatus.OPEN);
        p1.setTitle("Exposed EC2");

        CloudFinding p3 = new CloudFinding();
        p3.setId(UUID.randomUUID());
        p3.setOrganizationId(orgId);
        p3.setCloudConnectionId(connectionId);
        p3.setResourceId(UUID.randomUUID());
        p3.setRuleId(Ec2PublicIpWithoutIgwPathRule.RULE_ID);
        p3.setFindingType(Ec2PublicIpWithoutIgwPathRule.FINDING_TYPE);
        p3.setSeverity(CloudFindingSeverity.LOW);
        p3.setStatus(CloudFindingStatus.OPEN);
        p3.setTitle("Public IP without IGW");

        CloudRiskScoreResponse response = policy.evaluate(
                orgId, connectionId, List.of(p1, p3), 0L, Map.of(connectionId, "Lab"), now);

        // CRITICAL (70 * 1.0) + LOW (5 * 0.7 = 3.5) = 73.5 -> 100 * 73.5 / 123.5 = 60 (HIGH)
        assertEquals(73.5, response.totalWeightedPoints());
        assertEquals(60, response.score());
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

    private record TopologyFixture(
            CloudResource vpc,
            CloudResource subnet,
            CloudResource igw,
            CloudResource rt,
            CloudResource sg,
            CloudResource ec2,
            List<CloudResource> resources,
            List<CloudResourceRelationship> relationships
    ) {
    }

    private TopologyFixture baseTopology(
            String publicIp,
            String ec2State,
            String lifecycle,
            boolean explicitAssociation,
            boolean isMainRt,
            List<Map<String, Object>> inboundRules) {

        CloudResource vpc = resource("VPC", "vpc-001", "available", "ACTIVE", Map.of());
        CloudResource subnet = resource("SUBNET", "subnet-pub", "available", "ACTIVE", Map.of("vpcId", "vpc-001"));
        CloudResource igw = resource("INTERNET_GATEWAY", "igw-001", "available", "ACTIVE", Map.of("attachedVpcIds", List.of("vpc-001")));
        CloudResource rt = resource("ROUTE_TABLE", "rtb-pub", "ACTIVE", "ACTIVE", Map.of(
                "vpcId", "vpc-001",
                "main", isMainRt,
                "routes", List.of(Map.of(
                        "destinationCidrBlock", "0.0.0.0/0",
                        "gatewayId", "igw-001",
                        "state", "active"
                ))
        ));
        CloudResource sg = resource("SECURITY_GROUP", "sg-pub", "ACTIVE", "ACTIVE", Map.of(
                "vpcId", "vpc-001",
                "inboundRules", inboundRules
        ));
        CloudResource ec2 = resource("EC2_INSTANCE", "i-pub", ec2State, lifecycle, Map.of(
                "vpcId", "vpc-001",
                "subnetId", "subnet-pub",
                "publicIp", publicIp
        ));

        List<CloudResourceRelationship> rels = new ArrayList<>();
        rels.add(rel(ec2, vpc, CloudResourceRelationshipReconciler.REL_RUNS_IN_VPC));
        rels.add(rel(ec2, subnet, CloudResourceRelationshipReconciler.REL_LOCATED_IN_SUBNET));
        rels.add(rel(ec2, sg, CloudResourceRelationshipReconciler.REL_USES_SECURITY_GROUP));
        rels.add(rel(subnet, vpc, CloudResourceRelationshipReconciler.REL_BELONGS_TO_VPC));
        rels.add(rel(rt, vpc, CloudResourceRelationshipReconciler.REL_BELONGS_TO_VPC));
        if (explicitAssociation) {
            rels.add(rel(rt, subnet, CloudResourceRelationshipReconciler.REL_ASSOCIATED_WITH_SUBNET));
        }
        rels.add(rel(rt, igw, CloudResourceRelationshipReconciler.REL_ROUTES_TO_GATEWAY));
        rels.add(rel(igw, vpc, CloudResourceRelationshipReconciler.REL_ATTACHED_TO_VPC));

        return new TopologyFixture(vpc, subnet, igw, rt, sg, ec2,
                List.of(vpc, subnet, igw, rt, sg, ec2), List.copyOf(rels));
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
                        yield store.stream()
                                .filter(f -> statuses.contains(f.getStatus()))
                                .toList();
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
