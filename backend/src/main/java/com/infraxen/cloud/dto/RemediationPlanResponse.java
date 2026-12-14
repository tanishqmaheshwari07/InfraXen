package com.infraxen.cloud.dto;

import com.infraxen.cloud.dto.RemediationRecommendationResponse.RemediationStep;
import com.infraxen.cloud.entity.CloudFindingSeverity;
import com.infraxen.cloud.entity.CloudFindingStatus;
import com.infraxen.cloud.remediation.RemediationPriority;
import com.infraxen.cloud.remediation.RemediationSafetyLevel;

import java.util.List;
import java.util.UUID;

public record RemediationPlanResponse(
        UUID planId,
        UUID findingId,
        String ruleId,
        String findingTitle,
        String findingType,
        CloudFindingSeverity severity,
        CloudFindingStatus status,
        UUID resourceId,
        UUID cloudConnectionId,
        String planTitle,
        String planSummary,
        String rootCause,
        List<RemediationStep> steps,
        List<String> prerequisites,
        String expectedOutcome,
        List<String> verificationChecklist,
        RemediationSafetyLevel safetyLevel,
        RemediationPriority priority,
        boolean reversible,
        boolean manualActionRequired,
        boolean requiresManualApproval,
        String impactWarning,
        boolean executionSupported
) {
}
