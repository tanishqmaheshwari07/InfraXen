package com.infraxen.cloud.service.impl;

import com.infraxen.cloud.dto.CloudResourceGraphEdgeResponse;
import com.infraxen.cloud.dto.CloudResourceGraphNodeResponse;
import com.infraxen.cloud.dto.CloudResourceGraphResponse;
import com.infraxen.cloud.dto.CloudResourceResponse;
import com.infraxen.cloud.dto.PagedResponse;
import com.infraxen.cloud.entity.CloudConnection;
import com.infraxen.cloud.entity.CloudResource;
import com.infraxen.cloud.entity.CloudResourceRelationship;
import com.infraxen.cloud.repository.CloudConnectionRepository;
import com.infraxen.cloud.repository.CloudResourceRelationshipRepository;
import com.infraxen.cloud.repository.CloudResourceRepository;
import com.infraxen.cloud.service.CloudInventoryService;
import com.infraxen.common.exception.ResourceNotFoundException;
import com.infraxen.organization.service.OrganizationAuthorizationService;

import lombok.RequiredArgsConstructor;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.OffsetDateTime;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class CloudInventoryServiceImpl implements CloudInventoryService {

    private static final Set<String> ALLOWED_PROVIDERS = Set.of("AWS", "AZURE", "GCP");
    private static final Set<String> ALLOWED_LIFECYCLE_STATUSES = Set.of("ACTIVE", "STALE", "DELETED");
    private static final Set<String> ALLOWED_SORT_FIELDS = Set.of(
            "discoveredAt",
            "lastSeenAt",
            "resourceName",
            "region",
            "resourceType",
            "status",
            "lifecycleStatus"
    );
    private static final int MAX_FILTER_LENGTH = 50;
    private static final int MAX_PAGE_SIZE = 100;
    private static final int MAX_GRAPH_NODES = 500;

    private final CloudResourceRepository cloudResourceRepository;
    private final CloudConnectionRepository cloudConnectionRepository;
    private final CloudResourceRelationshipRepository cloudResourceRelationshipRepository;
    private final OrganizationAuthorizationService authorizationService;

    @Override
    @Transactional(readOnly = true)
    public PagedResponse<CloudResourceResponse> getOrganizationInventory(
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
            String direction) {

        authorizationService.requireMembership(userId, organizationId);

        if (page < 0) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Page index must be zero or greater"
            );
        }
        if (size < 1 || size > MAX_PAGE_SIZE) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Page size must be between 1 and " + MAX_PAGE_SIZE
            );
        }

        String validatedSortBy = validateSortBy(sortBy);
        Sort.Direction sortDirection = validateDirection(direction);

        String normalizedResourceType = normalizeResourceType(resourceType);
        String normalizedRegion = normalizeRegion(region);
        String normalizedProvider = normalizeProvider(provider);
        String normalizedLifecycleStatus = normalizeLifecycleStatus(lifecycleStatus);

        Pageable pageable = PageRequest.of(page, size, Sort.by(sortDirection, validatedSortBy));

        Page<CloudResource> resultPage = cloudResourceRepository.findOrganizationInventory(
                organizationId,
                normalizedResourceType,
                normalizedRegion,
                cloudConnectionId,
                normalizedProvider,
                normalizedLifecycleStatus,
                staleOnly,
                pageable
        );

        Map<UUID, OffsetDateTime> lastSuccessfulSyncByConnection = new HashMap<>();
        for (CloudConnection conn : cloudConnectionRepository.findAllByOrganizationId(organizationId)) {
            if (conn.getId() != null && conn.getLastSuccessfulSyncAt() != null) {
                lastSuccessfulSyncByConnection.put(conn.getId(), conn.getLastSuccessfulSyncAt());
            }
        }

        return PagedResponse.fromPage(
                resultPage,
                resource -> CloudResourceResponse.fromEntity(
                        resource,
                        lastSuccessfulSyncByConnection.get(resource.getCloudConnectionId())
                )
        );
    }

    @Override
    @Transactional(readOnly = true)
    public PagedResponse<CloudResourceResponse> getConnectionInventory(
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
            String direction) {

        authorizationService.requireMembership(userId, organizationId);

        cloudConnectionRepository
                .findByIdAndOrganizationId(connectionId, organizationId)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND,
                        "Cloud connection not found"
                ));

        return getOrganizationInventory(
                userId,
                organizationId,
                resourceType,
                region,
                connectionId,
                provider,
                lifecycleStatus,
                staleOnly,
                page,
                size,
                sortBy,
                direction
        );
    }

    @Override
    @Transactional(readOnly = true)
    public CloudResourceResponse getResourceDetails(
            UUID userId,
            UUID organizationId,
            UUID resourceId) {

        authorizationService.requireMembership(userId, organizationId);

        CloudResource resource = cloudResourceRepository
                .findByIdAndOrganizationId(resourceId, organizationId)
                .orElseThrow(() -> new ResourceNotFoundException("Cloud resource not found"));

        OffsetDateTime lastSuccessfulSyncAt = cloudConnectionRepository
                .findByIdAndOrganizationId(resource.getCloudConnectionId(), organizationId)
                .map(CloudConnection::getLastSuccessfulSyncAt)
                .orElse(null);

        return CloudResourceResponse.fromEntity(resource, lastSuccessfulSyncAt);
    }

    @Override
    @Transactional(readOnly = true)
    public CloudResourceGraphResponse getResourceGraph(
            UUID userId,
            UUID organizationId,
            UUID cloudConnectionId,
            String lifecycleStatus,
            int limit) {

        authorizationService.requireMembership(userId, organizationId);

        if (limit < 1 || limit > MAX_GRAPH_NODES) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Graph node limit must be between 1 and " + MAX_GRAPH_NODES
            );
        }

        if (cloudConnectionId != null) {
            cloudConnectionRepository
                    .findByIdAndOrganizationId(cloudConnectionId, organizationId)
                    .orElseThrow(() -> new ResponseStatusException(
                            HttpStatus.NOT_FOUND,
                            "Cloud connection not found"
                    ));
        }

        String normalizedLifecycleStatus = normalizeLifecycleStatus(lifecycleStatus);

        Page<CloudResource> nodePage = cloudResourceRepository.findOrganizationInventory(
                organizationId,
                null,
                null,
                cloudConnectionId,
                null,
                normalizedLifecycleStatus,
                null,
                PageRequest.of(0, limit, Sort.by(Sort.Direction.DESC, "discoveredAt"))
        );

        if (nodePage.isEmpty()) {
            return new CloudResourceGraphResponse(
                    organizationId,
                    cloudConnectionId,
                    0,
                    0,
                    false,
                    java.util.List.of(),
                    java.util.List.of()
            );
        }

        java.util.List<CloudResourceGraphNodeResponse> nodes = nodePage.getContent().stream()
                .map(CloudResourceGraphNodeResponse::fromEntity)
                .toList();

        java.util.Set<UUID> nodeIds = nodePage.getContent().stream()
                .map(CloudResource::getId)
                .collect(java.util.stream.Collectors.toSet());

        java.util.List<CloudResourceRelationship> relationships =
                cloudResourceRelationshipRepository.findGraphEdges(
                        organizationId,
                        cloudConnectionId,
                        nodeIds
                );

        java.util.List<CloudResourceGraphEdgeResponse> edges = relationships.stream()
                .map(CloudResourceGraphEdgeResponse::fromEntity)
                .toList();

        return new CloudResourceGraphResponse(
                organizationId,
                cloudConnectionId,
                nodes.size(),
                edges.size(),
                nodePage.hasNext(),
                nodes,
                edges
        );
    }

    private String validateSortBy(String sortBy) {
        if (sortBy == null || sortBy.isBlank()) {
            return "discoveredAt";
        }
        String trimmed = sortBy.trim();
        if (!ALLOWED_SORT_FIELDS.contains(trimmed)) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Invalid sortBy field"
            );
        }
        return trimmed;
    }

    private Sort.Direction validateDirection(String direction) {
        if (direction == null || direction.isBlank()) {
            return Sort.Direction.DESC;
        }
        String normalized = direction.trim().toLowerCase(Locale.ROOT);
        if ("asc".equals(normalized)) {
            return Sort.Direction.ASC;
        }
        if ("desc".equals(normalized)) {
            return Sort.Direction.DESC;
        }
        throw new ResponseStatusException(
                HttpStatus.BAD_REQUEST,
                "Invalid sort direction; must be 'asc' or 'desc'"
        );
    }

    private String normalizeResourceType(String resourceType) {
        if (resourceType == null || resourceType.isBlank()) {
            return null;
        }
        String trimmed = resourceType.trim().toUpperCase(Locale.ROOT);
        if (trimmed.length() > MAX_FILTER_LENGTH || !trimmed.matches("^[A-Z0-9_]+$")) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid resourceType filter");
        }
        return trimmed;
    }

    private String normalizeRegion(String region) {
        if (region == null || region.isBlank()) {
            return null;
        }
        String trimmed = region.trim().toLowerCase(Locale.ROOT);
        if (trimmed.length() > MAX_FILTER_LENGTH || !trimmed.matches("^[a-z0-9-]+$")) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid region filter");
        }
        return trimmed;
    }

    private String normalizeProvider(String provider) {
        if (provider == null || provider.isBlank()) {
            return null;
        }
        String trimmed = provider.trim().toUpperCase(Locale.ROOT);
        if (!ALLOWED_PROVIDERS.contains(trimmed)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid provider filter");
        }
        return trimmed;
    }

    private String normalizeLifecycleStatus(String lifecycleStatus) {
        if (lifecycleStatus == null || lifecycleStatus.isBlank()) {
            return null;
        }
        String trimmed = lifecycleStatus.trim().toUpperCase(Locale.ROOT);
        if (!ALLOWED_LIFECYCLE_STATUSES.contains(trimmed)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid lifecycleStatus filter");
        }
        return trimmed;
    }
}
