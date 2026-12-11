package com.infraxen.cloud.findings;

import com.infraxen.cloud.entity.CloudFindingSeverity;

import java.util.Map;
import java.util.UUID;

public record EvaluatedFinding(
        UUID organizationId,
        UUID cloudConnectionId,
        UUID resourceId,
        String ruleId,
        String findingType,
        CloudFindingSeverity severity,
        String title,
        String description,
        Map<String, Object> evidence
) {
}
