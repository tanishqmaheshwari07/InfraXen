package com.infraxen.cloud.dto;

import com.infraxen.cloud.entity.CloudResourceRelationship;

import java.time.OffsetDateTime;
import java.util.Map;
import java.util.UUID;

public record CloudResourceRelationshipResponse(
        UUID id,
        UUID organizationId,
        UUID cloudConnectionId,
        UUID sourceResourceId,
        UUID targetResourceId,
        String relationshipType,
        Map<String, Object> metadata,
        OffsetDateTime createdAt,
        OffsetDateTime updatedAt
) {

    public static CloudResourceRelationshipResponse fromEntity(CloudResourceRelationship relationship) {
        return new CloudResourceRelationshipResponse(
                relationship.getId(),
                relationship.getOrganizationId(),
                relationship.getCloudConnectionId(),
                relationship.getSourceResourceId(),
                relationship.getTargetResourceId(),
                relationship.getRelationshipType(),
                relationship.getMetadata() == null ? Map.of() : relationship.getMetadata(),
                relationship.getCreatedAt(),
                relationship.getUpdatedAt()
        );
    }
}
