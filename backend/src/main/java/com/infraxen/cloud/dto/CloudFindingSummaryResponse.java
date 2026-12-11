package com.infraxen.cloud.dto;

import java.util.Map;
import java.util.UUID;

public record CloudFindingSummaryResponse(
        UUID organizationId,
        UUID cloudConnectionId,
        long totalFindings,
        Map<String, Long> countsByStatus,
        Map<String, Long> countsBySeverity
) {
}
