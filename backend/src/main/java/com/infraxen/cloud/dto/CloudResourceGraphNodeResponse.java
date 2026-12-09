package com.infraxen.cloud.dto;

import com.infraxen.cloud.entity.CloudResource;

import java.util.Map;
import java.util.UUID;

public record CloudResourceGraphNodeResponse(
        UUID id,
        UUID cloudConnectionId,
        String provider,
        String resourceType,
        String externalResourceId,
        String label,
        String region,
        String status,
        String lifecycleStatus,
        Map<String, Object> details
) {

    public CloudResourceGraphNodeResponse(
            UUID id,
            UUID cloudConnectionId,
            String provider,
            String resourceType,
            String externalResourceId,
            String label,
            String region,
            String status,
            String lifecycleStatus) {
        this(id, cloudConnectionId, provider, resourceType, externalResourceId,
                label, region, status, lifecycleStatus, Map.of());
    }

    public static CloudResourceGraphNodeResponse fromEntity(CloudResource resource) {
        String label = resource.getResourceName() != null && !resource.getResourceName().isBlank()
                ? resource.getResourceName()
                : resource.getExternalResourceId();

        return new CloudResourceGraphNodeResponse(
                resource.getId(),
                resource.getCloudConnectionId(),
                resource.getProvider(),
                resource.getResourceType(),
                resource.getExternalResourceId(),
                label,
                resource.getRegion(),
                resource.getStatus(),
                resource.getLifecycleStatus(),
                resource.getDetails() == null ? Map.of() : resource.getDetails()
        );
    }
}
