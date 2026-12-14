package com.infraxen.cloud.service;

import com.infraxen.cloud.dto.CloudFindingResponse;
import com.infraxen.cloud.dto.CloudFindingSummaryResponse;
import com.infraxen.cloud.dto.PagedResponse;
import com.infraxen.cloud.dto.RemediationImpactResponse;
import com.infraxen.cloud.dto.RemediationPlanResponse;
import com.infraxen.cloud.dto.RemediationRecommendationResponse;

import java.util.UUID;

public interface CloudFindingsService {

    PagedResponse<CloudFindingResponse> getFindings(
            UUID userId,
            UUID organizationId,
            UUID cloudConnectionId,
            UUID resourceId,
            String severity,
            String status,
            String findingType,
            String ruleId,
            int page,
            int size,
            String sortBy,
            String direction
    );

    CloudFindingResponse getFindingDetails(
            UUID userId,
            UUID organizationId,
            UUID findingId
    );

    CloudFindingResponse updateFindingStatus(
            UUID userId,
            UUID organizationId,
            UUID findingId,
            String targetStatus
    );

    CloudFindingSummaryResponse getFindingsSummary(
            UUID userId,
            UUID organizationId,
            UUID cloudConnectionId
    );

    default RemediationRecommendationResponse getFindingRemediation(
            UUID userId,
            UUID organizationId,
            UUID findingId) {
        throw new UnsupportedOperationException("Finding remediation is not implemented");
    }

    default RemediationPlanResponse getFindingRemediationPlan(
            UUID userId,
            UUID organizationId,
            UUID findingId) {
        throw new UnsupportedOperationException("Finding remediation plan is not implemented");
    }

    default RemediationImpactResponse getFindingRemediationImpact(
            UUID userId,
            UUID organizationId,
            UUID findingId,
            int maxDepth) {
        throw new UnsupportedOperationException("Finding remediation impact is not implemented");
    }
}
