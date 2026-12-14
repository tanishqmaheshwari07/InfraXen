package com.infraxen.cloud.remediation;

import com.infraxen.cloud.dto.RemediationPlanResponse;
import com.infraxen.cloud.dto.RemediationRecommendationResponse;
import com.infraxen.cloud.dto.RemediationRecommendationResponse.RemediationStep;
import com.infraxen.cloud.entity.CloudFinding;
import com.infraxen.cloud.entity.CloudFindingSeverity;
import com.infraxen.cloud.entity.CloudFindingStatus;
import com.infraxen.cloud.findings.rules.Ec2PublicExposurePathRule;
import com.infraxen.cloud.findings.rules.Ec2PublicIpWithoutIgwPathRule;
import com.infraxen.cloud.findings.rules.MissingSubnetRelationshipRule;
import com.infraxen.cloud.findings.rules.MissingVpcRelationshipRule;
import com.infraxen.cloud.findings.rules.SecurityGroupUnrestrictedIngressRule;
import com.infraxen.cloud.findings.rules.StaleInventoryRule;
import com.infraxen.cloud.findings.rules.UnattachedEbsVolumeRule;
import com.infraxen.cloud.findings.rules.UnattachedNetworkInterfaceRule;
import com.infraxen.cloud.findings.rules.UnencryptedAttachedEbsRule;
import com.infraxen.cloud.findings.rules.UnusedNatGatewayRule;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RemediationPlanBuilderTest {

    private final RemediationRecommendationCatalog catalog = new RemediationRecommendationCatalog();
    private final RemediationPlanBuilder planBuilder = new RemediationPlanBuilder();

    @Test
    void buildPlan_coversAllPersistedRuleIdsWithOrderedStepsAndSafetyMetadata() {
        List<String> allRuleIds = List.of(
                UnattachedEbsVolumeRule.RULE_ID,
                MissingVpcRelationshipRule.RULE_ID,
                MissingSubnetRelationshipRule.RULE_ID,
                UnattachedNetworkInterfaceRule.RULE_ID,
                StaleInventoryRule.RULE_ID,
                StaleInventoryRule.RESOURCE_RULE_ID,
                Ec2PublicExposurePathRule.RULE_ID,
                Ec2PublicIpWithoutIgwPathRule.RULE_ID,
                SecurityGroupUnrestrictedIngressRule.RULE_ID,
                UnusedNatGatewayRule.RULE_ID,
                UnencryptedAttachedEbsRule.RULE_ID
        );

        for (String ruleId : allRuleIds) {
            CloudFinding finding = finding(ruleId, CloudFindingSeverity.HIGH, Map.of());
            RemediationRecommendationResponse rec = catalog.recommend(finding);
            RemediationPlanResponse plan = planBuilder.buildPlan(finding, rec);

            assertNotNull(plan.planId());
            assertEquals(finding.getId(), plan.findingId());
            assertEquals(ruleId, plan.ruleId());
            assertFalse(plan.executionSupported());
            assertTrue(plan.manualActionRequired());
            assertEquals(rec.safetyLevel(), plan.safetyLevel());
            assertEquals(rec.priority(), plan.priority());
            assertEquals(rec.reversible(), plan.reversible());
            assertEquals(rec.requiresManualApproval(), plan.requiresManualApproval());
            assertEquals(rec.impactWarning(), plan.impactWarning());
            assertEquals(rec.prerequisites(), plan.prerequisites());
            assertEquals(rec.verificationSteps(), plan.verificationChecklist());
            assertFalse(plan.steps().isEmpty());

            // Verify sequential unique 1..N ordering and phase order
            int lastPhaseRank = 0;
            for (int i = 0; i < plan.steps().size(); i++) {
                RemediationStep step = plan.steps().get(i);
                assertEquals(i + 1, step.order());
                int phaseRank = phaseRank(step.stepType());
                assertTrue(phaseRank >= lastPhaseRank, "Out-of-order step phase for " + ruleId);
                lastPhaseRank = phaseRank;
            }
        }
    }

    @Test
    void buildPlan_unknownRuleIdAndNullEvidenceProduceInvestigationOnlyPlan() {
        CloudFinding unknown = finding("UNKNOWN_RULE_XYZ", CloudFindingSeverity.MEDIUM, null);
        RemediationRecommendationResponse rec = catalog.recommend(unknown);
        RemediationPlanResponse plan = planBuilder.buildPlan(unknown, rec);

        assertEquals(RemediationSafetyLevel.INVESTIGATION_ONLY, plan.safetyLevel());
        assertTrue(plan.requiresManualApproval());
        assertFalse(plan.executionSupported());
        assertFalse(plan.prerequisites().isEmpty());
        assertFalse(plan.impactWarning().isBlank());
        assertEquals(4, plan.steps().size());
        assertEquals(RemediationStepType.INVESTIGATION, plan.steps().get(0).stepType());
        assertEquals(RemediationStepType.PREREQUISITE, plan.steps().get(1).stepType());
        assertEquals(RemediationStepType.CORRECTIVE_ACTION, plan.steps().get(2).stepType());
        assertEquals(RemediationStepType.VERIFICATION, plan.steps().get(3).stepType());

        // Stable deterministic planId for same finding + rule
        assertEquals(plan.planId(), planBuilder.buildPlan(unknown, rec).planId());
    }

    private int phaseRank(RemediationStepType type) {
        return switch (type) {
            case INVESTIGATION -> 1;
            case PREREQUISITE -> 2;
            case CORRECTIVE_ACTION -> 3;
            case VERIFICATION -> 4;
        };
    }

    private CloudFinding finding(String ruleId, CloudFindingSeverity severity, Map<String, Object> evidence) {
        CloudFinding f = new CloudFinding();
        f.setId(UUID.randomUUID());
        f.setOrganizationId(UUID.randomUUID());
        f.setCloudConnectionId(UUID.randomUUID());
        f.setResourceId(UUID.randomUUID());
        f.setRuleId(ruleId);
        f.setFindingType("TEST_TYPE");
        f.setSeverity(severity);
        f.setTitle("Test finding for " + ruleId);
        f.setDescription("Test description");
        f.setStatus(CloudFindingStatus.OPEN);
        f.setEvidence(evidence);
        return f;
    }
}
