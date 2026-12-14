package com.infraxen.cloud.risk;

import com.infraxen.cloud.dto.CloudRiskScoreResponse;
import com.infraxen.cloud.entity.CloudFinding;
import com.infraxen.cloud.entity.CloudFindingSeverity;
import com.infraxen.cloud.entity.CloudFindingStatus;
import org.junit.jupiter.api.Test;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class RiskScoringPolicyTest {

    private final RiskScoringPolicy policy = new RiskScoringPolicy();
    private final UUID orgId = UUID.randomUUID();
    private final UUID connA = UUID.randomUUID();
    private final UUID connB = UUID.randomUUID();
    private final OffsetDateTime now = OffsetDateTime.now();

    @Test
    void evaluate_emptyFindings_returnsZeroLowRisk() {
        CloudRiskScoreResponse result = policy.evaluate(
                orgId, null, List.of(), 0L, Map.of(connA, "AWS Prod"), now);

        assertEquals(0, result.score());
        assertEquals(RiskLevel.LOW, result.riskLevel());
        assertEquals(0.0, result.totalWeightedPoints());
        assertEquals(0L, result.activeFindingCount());
        assertEquals(0L, result.resolvedFindingCount());
        assertTrue(result.topRiskDrivers().isEmpty());
        assertEquals(5, result.breakdownBySeverity().size());
        assertEquals(1, result.connectionBreakdown().size());
        assertEquals(0, result.connectionBreakdown().get(0).score());
    }

    @Test
    void evaluate_onlyResolvedFindings_returnsZeroScoreWithResolvedCount() {
        CloudFinding resolvedCritical = finding(
                connA, UUID.randomUUID(), "FUTURE_CRITICAL_RULE", "SECURITY_EXPOSURE",
                CloudFindingSeverity.CRITICAL, CloudFindingStatus.RESOLVED);

        CloudRiskScoreResponse result = policy.evaluate(
                orgId, connA, List.of(resolvedCritical), 3L, Map.of(connA, "AWS Prod"), now);

        assertEquals(0, result.score());
        assertEquals(RiskLevel.LOW, result.riskLevel());
        assertEquals(0L, result.activeFindingCount());
        assertEquals(3L, result.resolvedFindingCount());
    }

    @Test
    void evaluate_statusWeights_openFullAcknowledgedHalf() {
        CloudFinding openEbs = finding(
                connA, UUID.randomUUID(), "EBS_POTENTIALLY_UNATTACHED", "COST_OBSERVATION",
                CloudFindingSeverity.MEDIUM, CloudFindingStatus.OPEN);
        CloudFinding ackEbs = finding(
                connA, UUID.randomUUID(), "EBS_POTENTIALLY_UNATTACHED", "COST_OBSERVATION",
                CloudFindingSeverity.MEDIUM, CloudFindingStatus.ACKNOWLEDGED);

        CloudRiskScoreResponse openOnly = policy.evaluate(
                orgId, connA, List.of(openEbs), 0L, Map.of(connA, "Conn A"), now);
        CloudRiskScoreResponse ackOnly = policy.evaluate(
                orgId, connA, List.of(ackEbs), 0L, Map.of(connA, "Conn A"), now);

        assertEquals(15.0, openOnly.totalWeightedPoints());
        assertEquals(23, openOnly.score());
        assertEquals(RiskLevel.LOW == openOnly.riskLevel(), false);
        assertEquals(RiskLevel.MODERATE, openOnly.riskLevel());

        assertEquals(7.5, ackOnly.totalWeightedPoints());
        assertEquals(13, ackOnly.score());
        assertEquals(RiskLevel.LOW, ackOnly.riskLevel());
    }

    @Test
    void evaluate_resourceCoOccurrence_dampensSecondaryFindingsOnSameResource() {
        UUID eniResourceId = UUID.randomUUID();
        CloudFinding eniUnused = finding(
                connA, eniResourceId, "ENI_POTENTIALLY_UNUSED", "UNUSED_NETWORK_RESOURCE",
                CloudFindingSeverity.LOW, CloudFindingStatus.OPEN); // 5 * 0.9 = 4.5
        CloudFinding missingVpc = finding(
                connA, eniResourceId, "RESOURCE_MISSING_VPC_RELATIONSHIP", "TOPOLOGY_GAP",
                CloudFindingSeverity.LOW, CloudFindingStatus.OPEN); // 5 * 1.0 = 5.0 (primary)
        CloudFinding missingSubnet = finding(
                connA, eniResourceId, "RESOURCE_MISSING_SUBNET_RELATIONSHIP", "TOPOLOGY_GAP",
                CloudFindingSeverity.LOW, CloudFindingStatus.OPEN); // 5 * 1.0 = 5.0 (secondary)

        CloudRiskScoreResponse result = policy.evaluate(
                orgId, connA, List.of(eniUnused, missingVpc, missingSubnet), 0L, Map.of(connA, "Conn A"), now);

        assertEquals(14.5, result.rawWeightedPoints());
        // 5.0 + 0.35*(5.0) + 0.35*(4.5) = 8.324999... in IEEE-754 double -> 8.32
        assertEquals(8.32, result.totalWeightedPoints());
        assertEquals(14, result.score());
        assertEquals(RiskLevel.LOW, result.riskLevel());
    }

    @Test
    void evaluate_lowAndInfoCap_preventsNoiseFromReachingCritical() {
        List<CloudFinding> manyLowFindings = new ArrayList<>();
        for (int i = 0; i < 40; i++) {
            manyLowFindings.add(finding(
                    connA, UUID.randomUUID(), "RESOURCE_MISSING_VPC_RELATIONSHIP", "TOPOLOGY_GAP",
                    CloudFindingSeverity.LOW, CloudFindingStatus.OPEN));
        }

        CloudRiskScoreResponse result = policy.evaluate(
                orgId, connA, manyLowFindings, 0L, Map.of(connA, "Conn A"), now);

        assertEquals(200.0, result.rawWeightedPoints());
        assertEquals(30.0, result.totalWeightedPoints());
        assertEquals(38, result.score());
        assertEquals(RiskLevel.MODERATE, result.riskLevel());
    }

    @Test
    void evaluate_allSeveritiesAndCriticalThresholds_calibratedAndDeterministic() {
        CloudFinding critical1 = finding(
                connA, UUID.randomUUID(), "PUBLIC_S3_BUCKET", "SECURITY_EXPOSURE",
                CloudFindingSeverity.CRITICAL, CloudFindingStatus.OPEN); // 70
        CloudFinding critical2 = finding(
                connB, UUID.randomUUID(), "OPEN_SECURITY_GROUP", "SECURITY_EXPOSURE",
                CloudFindingSeverity.CRITICAL, CloudFindingStatus.OPEN); // 70
        CloudFinding high1 = finding(
                connA, UUID.randomUUID(), "UNENCRYPTED_EBS", "SECURITY_EXPOSURE",
                CloudFindingSeverity.HIGH, CloudFindingStatus.OPEN); // 35
        CloudFinding infoConn = finding(
                connB, null, "INVENTORY_POTENTIALLY_STALE", "STALE_INVENTORY",
                CloudFindingSeverity.INFO, CloudFindingStatus.OPEN); // 0.6

        List<CloudFinding> inputOrder1 = List.of(critical1, critical2, high1, infoConn);
        List<CloudFinding> inputOrder2 = new ArrayList<>(inputOrder1);
        Collections.reverse(inputOrder2);

        Map<UUID, String> names = Map.of(connA, "AWS Prod", connB, "AWS Staging");
        CloudRiskScoreResponse res1 = policy.evaluate(orgId, null, inputOrder1, 2L, names, now);
        CloudRiskScoreResponse res2 = policy.evaluate(orgId, null, inputOrder2, 2L, names, now);

        assertEquals(RiskLevel.CRITICAL, res1.riskLevel());
        assertTrue(res1.score() >= 70);
        assertEquals(res1.score(), res2.score());
        assertEquals(res1.totalWeightedPoints(), res2.totalWeightedPoints());
        assertEquals(res1.topRiskDrivers(), res2.topRiskDrivers());
        assertEquals(res1.connectionBreakdown(), res2.connectionBreakdown());

        assertEquals(RiskLevel.LOW, RiskScoringPolicy.classifyRiskLevel(0));
        assertEquals(RiskLevel.LOW, RiskScoringPolicy.classifyRiskLevel(19));
        assertEquals(RiskLevel.MODERATE, RiskScoringPolicy.classifyRiskLevel(20));
        assertEquals(RiskLevel.MODERATE, RiskScoringPolicy.classifyRiskLevel(44));
        assertEquals(RiskLevel.HIGH, RiskScoringPolicy.classifyRiskLevel(45));
        assertEquals(RiskLevel.HIGH, RiskScoringPolicy.classifyRiskLevel(69));
        assertEquals(RiskLevel.CRITICAL, RiskScoringPolicy.classifyRiskLevel(70));
        assertEquals(RiskLevel.CRITICAL, RiskScoringPolicy.classifyRiskLevel(100));
    }

    private CloudFinding finding(
            UUID connId,
            UUID resourceId,
            String ruleId,
            String findingType,
            CloudFindingSeverity severity,
            CloudFindingStatus status) {
        CloudFinding f = new CloudFinding();
        f.setId(UUID.randomUUID());
        f.setOrganizationId(orgId);
        f.setCloudConnectionId(connId);
        f.setResourceId(resourceId);
        f.setRuleId(ruleId);
        f.setFindingType(findingType);
        f.setSeverity(severity);
        f.setStatus(status);
        f.setTitle("Finding: " + ruleId);
        f.setDescription("Deterministic test finding");
        return f;
    }
}
