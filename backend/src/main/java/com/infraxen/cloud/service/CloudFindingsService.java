package com.infraxen.cloud.service;

import com.infraxen.cloud.dto.CloudFindingResponse;
import com.infraxen.cloud.dto.CloudFindingSummaryResponse;
import com.infraxen.cloud.dto.PagedResponse;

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
}
