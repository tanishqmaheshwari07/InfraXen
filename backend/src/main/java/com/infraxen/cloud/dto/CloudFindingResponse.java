package com.infraxen.cloud.dto;

import com.infraxen.cloud.entity.CloudFinding;
import com.infraxen.cloud.entity.CloudFindingSeverity;
import com.infraxen.cloud.entity.CloudFindingStatus;

import java.time.OffsetDateTime;
import java.util.Map;
import java.util.UUID;

public record CloudFindingResponse(
        UUID id,
        UUID organizationId,
        UUID cloudConnectionId,
        UUID resourceId,
        String ruleId,
        String findingType,
        CloudFindingSeverity severity,
        String title,
        String description,
        CloudFindingStatus status,
        Map<String, Object> evidence,
        OffsetDateTime firstDetectedAt,
        OffsetDateTime lastDetectedAt,
        OffsetDateTime lastEvaluatedAt,
        OffsetDateTime resolvedAt,
        OffsetDateTime createdAt,
        OffsetDateTime updatedAt
) {

    public static CloudFindingResponse fromEntity(CloudFinding finding) {
        return new CloudFindingResponse(
                finding.getId(),
                finding.getOrganizationId(),
                finding.getCloudConnectionId(),
                finding.getResourceId(),
                finding.getRuleId(),
                finding.getFindingType(),
                finding.getSeverity(),
                finding.getTitle(),
                finding.getDescription(),
                finding.getStatus(),
                finding.getEvidence() == null ? Map.of() : Map.copyOf(finding.getEvidence()),
                finding.getFirstDetectedAt(),
                finding.getLastDetectedAt(),
                finding.getLastEvaluatedAt(),
                finding.getResolvedAt(),
                finding.getCreatedAt(),
                finding.getUpdatedAt()
        );
    }
}
