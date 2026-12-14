package com.infraxen.cloud.remediation;

import com.infraxen.cloud.dto.RemediationRecommendationResponse;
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

class RemediationRecommendationCatalogTest {

    private final RemediationRecommendationCatalog catalog = new RemediationRecommendationCatalog();

    @Test
    void recommend_coversAllPersistedRuleIdsWithRequiredMetadataAndNoExecution() {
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

            assertEquals(finding.getId(), rec.findingId());
            assertEquals(ruleId, rec.ruleId());
            assertFalse(rec.executionSupported(), "executionSupported must remain false for " + ruleId);
            assertNotNull(rec.priority());
            assertNotNull(rec.safetyLevel());
            assertFalse(rec.rootCause().isBlank());
            assertFalse(rec.whyItMatters().isBlank());
            assertFalse(rec.recommendedAction().isBlank());
            assertFalse(rec.impactWarning().isBlank());
            assertFalse(rec.expectedOutcome().isBlank());
            assertFalse(rec.recommendedSteps().isEmpty());
            assertFalse(rec.prerequisites().isEmpty());
            assertFalse(rec.verificationSteps().isEmpty());

            boolean hasInvestigation = rec.recommendedSteps().stream()
                    .anyMatch(s -> s.stepType() == RemediationStepType.INVESTIGATION);
            boolean hasVerification = rec.recommendedSteps().stream()
                    .anyMatch(s -> s.stepType() == RemediationStepType.VERIFICATION);
            assertTrue(hasInvestigation, "Expected investigation step for " + ruleId);
            assertTrue(hasVerification, "Expected verification step for " + ruleId);

            // Ensure no executable destructive AWS CLI commands are emitted
            for (RemediationRecommendationResponse.RemediationStep step : rec.recommendedSteps()) {
                String lower = step.detail().toLowerCase();
                assertFalse(lower.contains("aws ec2 delete-"), "Must not emit destructive CLI: " + ruleId);
                assertFalse(lower.contains("aws ec2 terminate-"), "Must not emit destructive CLI: " + ruleId);
            }
        }
    }

    @Test
    void recommend_enrichesFromEvidenceAndHandlesNullEvidenceGracefully() {
        CloudFinding ebs = finding(
                UnattachedEbsVolumeRule.RULE_ID,
                CloudFindingSeverity.MEDIUM,
                Map.of("volumeId", "vol-0abc123", "sizeGiB", 100)
        );
        RemediationRecommendationResponse ebsRec = catalog.recommend(ebs);
        assertTrue(ebsRec.rootCause().contains("vol-0abc123"));
        assertTrue(ebsRec.rootCause().contains("100 GiB"));
        assertEquals(RemediationPriority.MEDIUM, ebsRec.priority());
        assertEquals(RemediationSafetyLevel.HIGH_IMPACT, ebsRec.safetyLevel());
        assertFalse(ebsRec.reversible());
        assertTrue(ebsRec.requiresManualApproval());

        CloudFinding ec2Exposed = finding(
                Ec2PublicExposurePathRule.RULE_ID,
                CloudFindingSeverity.CRITICAL,
                null
        );
        RemediationRecommendationResponse ec2Rec = catalog.recommend(ec2Exposed);
        assertEquals(RemediationPriority.IMMEDIATE, ec2Rec.priority());
        assertFalse(ec2Rec.executionSupported());
        assertFalse(ec2Rec.rootCause().isBlank());
    }

    @Test
    void recommend_unknownRuleIdFallsBackGracefullyToInvestigationGuidance() {
        CloudFinding unknown = finding("FUTURE_UNKNOWN_RULE", CloudFindingSeverity.HIGH, Map.of());
        RemediationRecommendationResponse rec = catalog.recommend(unknown);

        assertEquals("FUTURE_UNKNOWN_RULE", rec.ruleId());
        assertEquals(RemediationSafetyLevel.INVESTIGATION_ONLY, rec.safetyLevel());
        assertEquals(RemediationPriority.HIGH, rec.priority());
        assertTrue(rec.requiresManualApproval());
        assertFalse(rec.executionSupported());
        assertTrue(rec.rootCause().contains("FUTURE_UNKNOWN_RULE"));
        assertFalse(rec.recommendedSteps().isEmpty());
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
