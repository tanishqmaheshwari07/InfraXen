package com.infraxen.cloud.dto;

import com.infraxen.cloud.entity.CloudResourceRelationship;

import java.util.Map;
import java.util.UUID;

public record CloudResourceGraphEdgeResponse(
        UUID id,
        UUID cloudConnectionId,
        UUID sourceResourceId,
        UUID targetResourceId,
        String relationshipType,
        Map<String, Object> metadata
) {

    public static CloudResourceGraphEdgeResponse fromEntity(CloudResourceRelationship relationship) {
        return new CloudResourceGraphEdgeResponse(
                relationship.getId(),
                relationship.getCloudConnectionId(),
                relationship.getSourceResourceId(),
                relationship.getTargetResourceId(),
                relationship.getRelationshipType(),
                relationship.getMetadata() == null ? Map.of() : relationship.getMetadata()
        );
    }
}
