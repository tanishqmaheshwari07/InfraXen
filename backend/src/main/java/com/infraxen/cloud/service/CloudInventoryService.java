package com.infraxen.cloud.service;

import com.infraxen.cloud.dto.CloudResourceGraphResponse;
import com.infraxen.cloud.dto.CloudResourceGraphValidationResponse;
import com.infraxen.cloud.dto.CloudResourceRelationshipResponse;
import com.infraxen.cloud.dto.CloudResourceResponse;
import com.infraxen.cloud.dto.PagedResponse;

import java.util.UUID;

public interface CloudInventoryService {

    PagedResponse<CloudResourceResponse> getOrganizationInventory(
            UUID userId,
            UUID organizationId,
            String resourceType,
            String region,
            UUID cloudConnectionId,
            String provider,
            String lifecycleStatus,
            Boolean staleOnly,
            int page,
            int size,
            String sortBy,
            String direction
    );

    PagedResponse<CloudResourceResponse> getConnectionInventory(
            UUID userId,
            UUID organizationId,
            UUID connectionId,
            String resourceType,
            String region,
            String provider,
            String lifecycleStatus,
            Boolean staleOnly,
            int page,
            int size,
            String sortBy,
            String direction
    );

    CloudResourceResponse getResourceDetails(
            UUID userId,
            UUID organizationId,
            UUID resourceId
    );

    CloudResourceGraphResponse getResourceGraph(
            UUID userId,
            UUID organizationId,
            UUID cloudConnectionId,
            String lifecycleStatus,
            int limit
    );

    CloudResourceGraphValidationResponse validateResourceGraph(
            UUID userId,
            UUID organizationId,
            UUID cloudConnectionId,
            String lifecycleStatus
    );

    PagedResponse<CloudResourceRelationshipResponse> getOrganizationRelationships(
            UUID userId,
            UUID organizationId,
            UUID cloudConnectionId,
            String relationshipType,
            UUID sourceResourceId,
            UUID targetResourceId,
            int page,
            int size,
            String sortBy,
            String direction
    );

    PagedResponse<CloudResourceRelationshipResponse> getResourceRelationships(
            UUID userId,
            UUID organizationId,
            UUID resourceId,
            String relationshipType,
            String edgeDirection,
            int page,
            int size,
            String sortBy,
            String direction
    );
}
