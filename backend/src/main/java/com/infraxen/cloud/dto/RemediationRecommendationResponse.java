package com.infraxen.cloud.dto;

import com.infraxen.cloud.entity.CloudFindingSeverity;
import com.infraxen.cloud.entity.CloudFindingStatus;
import com.infraxen.cloud.remediation.RemediationPriority;
import com.infraxen.cloud.remediation.RemediationSafetyLevel;
import com.infraxen.cloud.remediation.RemediationStepType;

import java.util.List;
import java.util.UUID;

public record RemediationRecommendationResponse(
        UUID findingId,
        String ruleId,
        String findingTitle,
        String findingType,
        CloudFindingSeverity severity,
        CloudFindingStatus status,
        UUID resourceId,
        UUID cloudConnectionId,
        String rootCause,
        String whyItMatters,
        String recommendedAction,
        List<RemediationStep> recommendedSteps,
        RemediationPriority priority,
        RemediationSafetyLevel safetyLevel,
        boolean reversible,
        boolean requiresManualApproval,
        String impactWarning,
        List<String> prerequisites,
        String expectedOutcome,
        List<String> verificationSteps,
        boolean executionSupported
) {
    public record RemediationStep(
            int order,
            RemediationStepType stepType,
            String title,
            String detail,
            boolean manualActionRequired
    ) {
    }
}
