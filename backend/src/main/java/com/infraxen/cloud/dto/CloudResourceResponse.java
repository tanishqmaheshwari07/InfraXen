package com.infraxen.cloud.dto;

import com.infraxen.cloud.entity.CloudResource;

import java.time.OffsetDateTime;
import java.util.Map;
import java.util.UUID;

public record CloudResourceResponse(
        UUID id,
        UUID cloudConnectionId,
        String provider,
        String resourceType,
        String externalResourceId,
        String resourceName,
        String region,
        String status,
        String lifecycleStatus,
        Map<String, Object> details,
        OffsetDateTime discoveredAt,
        OffsetDateTime lastSeenAt,
        OffsetDateTime lastSuccessfulSyncAt,
        OffsetDateTime createdAt,
        OffsetDateTime updatedAt
) {

    public static CloudResourceResponse fromEntity(CloudResource resource) {
        return fromEntity(resource, null);
    }

    public static CloudResourceResponse fromEntity(
            CloudResource resource,
            OffsetDateTime lastSuccessfulSyncAt) {
        return new CloudResourceResponse(
                resource.getId(),
                resource.getCloudConnectionId(),
                resource.getProvider(),
                resource.getResourceType(),
                resource.getExternalResourceId(),
                resource.getResourceName(),
                resource.getRegion(),
                resource.getStatus(),
                resource.getLifecycleStatus(),
                resource.getDetails(),
                resource.getDiscoveredAt(),
                resource.getLastSeenAt(),
                lastSuccessfulSyncAt,
                resource.getCreatedAt(),
                resource.getUpdatedAt()
        );
    }
}
