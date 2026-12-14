package com.infraxen.cloud.remediation;

import com.infraxen.cloud.dto.RemediationPlanResponse;
import com.infraxen.cloud.dto.RemediationRecommendationResponse;
import com.infraxen.cloud.dto.RemediationRecommendationResponse.RemediationStep;
import com.infraxen.cloud.entity.CloudFinding;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

@Component
public class RemediationPlanBuilder {

    public RemediationPlanResponse buildPlan(
            CloudFinding finding,
            RemediationRecommendationResponse recommendation) {

        if (finding == null || recommendation == null) {
            throw new IllegalArgumentException("finding and recommendation must not be null");
        }

        String ruleId = finding.getRuleId() == null ? "" : finding.getRuleId().trim();
        UUID planId = stablePlanId(finding.getId(), ruleId);

        List<String> prerequisites = recommendation.prerequisites() == null
                ? List.of()
                : List.copyOf(recommendation.prerequisites());
        List<String> verificationChecklist = recommendation.verificationSteps() == null
                ? List.of()
                : List.copyOf(recommendation.verificationSteps());

        List<RemediationStep> orderedSteps = buildOrderedSteps(
                recommendation.recommendedSteps(),
                prerequisites
        );

        boolean manualActionRequired = orderedSteps.stream()
                .anyMatch(RemediationStep::manualActionRequired);

        String findingTitle = finding.getTitle() == null || finding.getTitle().isBlank()
                ? "Finding " + finding.getId()
                : finding.getTitle();

        String planTitle = "Remediation Plan: " + findingTitle;
        String planSummary = recommendation.recommendedAction();

        return new RemediationPlanResponse(
                planId,
                finding.getId(),
                finding.getRuleId(),
                findingTitle,
                finding.getFindingType(),
                finding.getSeverity(),
                finding.getStatus(),
                finding.getResourceId(),
                finding.getCloudConnectionId(),
                planTitle,
                planSummary,
                recommendation.rootCause(),
                orderedSteps,
                prerequisites,
                recommendation.expectedOutcome(),
                verificationChecklist,
                recommendation.safetyLevel(),
                recommendation.priority(),
                recommendation.reversible(),
                manualActionRequired,
                recommendation.requiresManualApproval(),
                recommendation.impactWarning(),
                false
        );
    }

    private UUID stablePlanId(UUID findingId, String ruleId) {
        String seed = "remediation-plan:" + findingId + ":" + ruleId;
        return UUID.nameUUIDFromBytes(seed.getBytes(StandardCharsets.UTF_8));
    }

    private List<RemediationStep> buildOrderedSteps(
            List<RemediationStep> rawSteps,
            List<String> prerequisites) {

        List<RemediationStep> investigation = new ArrayList<>();
        List<RemediationStep> prerequisiteSteps = new ArrayList<>();
        List<RemediationStep> corrective = new ArrayList<>();
        List<RemediationStep> verification = new ArrayList<>();

        if (rawSteps != null) {
            for (RemediationStep step : rawSteps) {
                if (step == null || step.stepType() == null) {
                    continue;
                }
                switch (step.stepType()) {
                    case INVESTIGATION -> investigation.add(step);
                    case PREREQUISITE -> prerequisiteSteps.add(step);
                    case CORRECTIVE_ACTION -> corrective.add(step);
                    case VERIFICATION -> verification.add(step);
                }
            }
        }

        if (prerequisiteSteps.isEmpty() && !prerequisites.isEmpty()) {
            prerequisiteSteps.add(new RemediationStep(
                    0,
                    RemediationStepType.PREREQUISITE,
                    "Verify prerequisites before manual changes",
                    String.join(" ", prerequisites),
                    false
            ));
        }

        List<RemediationStep> combined = new ArrayList<>(
                investigation.size() + prerequisiteSteps.size() + corrective.size() + verification.size()
        );
        combined.addAll(investigation);
        combined.addAll(prerequisiteSteps);
        combined.addAll(corrective);
        combined.addAll(verification);

        List<RemediationStep> normalized = new ArrayList<>(combined.size());
        for (int i = 0; i < combined.size(); i++) {
            RemediationStep step = combined.get(i);
            normalized.add(new RemediationStep(
                    i + 1,
                    step.stepType(),
                    step.title(),
                    step.detail(),
                    step.manualActionRequired()
            ));
        }
        return List.copyOf(normalized);
    }
}
