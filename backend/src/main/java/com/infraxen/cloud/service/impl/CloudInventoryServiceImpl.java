package com.infraxen.cloud.service.impl;

import com.infraxen.cloud.dto.CloudResourceGraphEdgeResponse;
import com.infraxen.cloud.dto.CloudResourceGraphNodeResponse;
import com.infraxen.cloud.dto.CloudResourceGraphResponse;
import com.infraxen.cloud.dto.CloudResourceGraphValidationFinding;
import com.infraxen.cloud.dto.CloudResourceGraphValidationResponse;
import com.infraxen.cloud.dto.CloudResourceRelationshipResponse;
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
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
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
    private static final Set<String> ALLOWED_RELATIONSHIP_SORT_FIELDS = Set.of(
            "createdAt",
            "updatedAt",
            "relationshipType"
    );
    private static final Set<String> ALLOWED_EDGE_DIRECTIONS = Set.of("ALL", "OUTGOING", "INCOMING");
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

        String normalizedLifecycleStatus = (lifecycleStatus == null || lifecycleStatus.isBlank())
                ? "ACTIVE"
                : normalizeLifecycleStatus(lifecycleStatus);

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
                    normalizedLifecycleStatus,
                    0,
                    0,
                    false,
                    Map.of(),
                    Map.of(),
                    java.util.List.of(),
                    java.util.List.of()
            );
        }

        java.util.List<CloudResourceGraphNodeResponse> nodes = nodePage.getContent().stream()
                .map(CloudResourceGraphNodeResponse::fromEntity)
                .toList();

        Map<String, Integer> countsByResourceType = new LinkedHashMap<>();
        Map<String, Integer> countsByLifecycleStatus = new LinkedHashMap<>();
        for (CloudResourceGraphNodeResponse node : nodes) {
            if (node.resourceType() != null) {
                countsByResourceType.merge(node.resourceType(), 1, Integer::sum);
            }
            if (node.lifecycleStatus() != null) {
                countsByLifecycleStatus.merge(node.lifecycleStatus(), 1, Integer::sum);
            }
        }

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
                .filter(rel -> nodeIds.contains(rel.getSourceResourceId())
                        && nodeIds.contains(rel.getTargetResourceId()))
                .map(CloudResourceGraphEdgeResponse::fromEntity)
                .toList();

        return new CloudResourceGraphResponse(
                organizationId,
                cloudConnectionId,
                normalizedLifecycleStatus,
                nodes.size(),
                edges.size(),
                nodePage.hasNext(),
                countsByResourceType,
                countsByLifecycleStatus,
                nodes,
                edges
        );
    }

    @Override
    @Transactional(readOnly = true)
    public CloudResourceGraphValidationResponse validateResourceGraph(
            UUID userId,
            UUID organizationId,
            UUID cloudConnectionId,
            String lifecycleStatus) {

        authorizationService.requireMembership(userId, organizationId);

        if (cloudConnectionId != null) {
            cloudConnectionRepository
                    .findByIdAndOrganizationId(cloudConnectionId, organizationId)
                    .orElseThrow(() -> new ResponseStatusException(
                            HttpStatus.NOT_FOUND,
                            "Cloud connection not found"
                    ));
        }

        String normalizedLifecycleStatus = (lifecycleStatus == null || lifecycleStatus.isBlank())
                ? "ACTIVE"
                : normalizeLifecycleStatus(lifecycleStatus);

        List<CloudResource> allResources = cloudResourceRepository.findOrganizationInventory(
                organizationId,
                null,
                null,
                cloudConnectionId,
                null,
                null,
                null,
                Pageable.unpaged()
        ).getContent();

        Map<UUID, CloudResource> allResourcesById = new HashMap<>();
        List<CloudResource> evaluatedNodes = new ArrayList<>();
        for (CloudResource resource : allResources) {
            if (resource.getId() != null) {
                allResourcesById.put(resource.getId(), resource);
            }
            if (normalizedLifecycleStatus.equals(resource.getLifecycleStatus())) {
                evaluatedNodes.add(resource);
            }
        }

        List<CloudResourceRelationship> relationships = cloudResourceRelationshipRepository
                .findAllByOrganizationIdAndOptionalCloudConnectionId(organizationId, cloudConnectionId);

        List<CloudResourceGraphValidationFinding> findings = new ArrayList<>();
        Set<String> seenEdgeKeys = new HashSet<>();
        Set<UUID> connectedResourceIds = new HashSet<>();

        for (CloudResourceRelationship rel : relationships) {
            String edgeKey = rel.getCloudConnectionId() + ":"
                    + rel.getSourceResourceId() + ":"
                    + rel.getTargetResourceId() + ":"
                    + rel.getRelationshipType();
            if (!seenEdgeKeys.add(edgeKey)) {
                findings.add(new CloudResourceGraphValidationFinding(
                        "DUPLICATE_RELATIONSHIP",
                        "ERROR",
                        rel.getSourceResourceId(),
                        rel.getTargetResourceId(),
                        rel.getRelationshipType(),
                        "Duplicate relationship edge detected for the same source, target, and relationship type"
                ));
            }

            CloudResource source = allResourcesById.get(rel.getSourceResourceId());
            CloudResource target = allResourcesById.get(rel.getTargetResourceId());

            if (source == null || target == null) {
                findings.add(new CloudResourceGraphValidationFinding(
                        "DANGLING_RELATIONSHIP",
                        "ERROR",
                        rel.getSourceResourceId(),
                        rel.getTargetResourceId(),
                        rel.getRelationshipType(),
                        "Relationship references a missing source or target resource in this organization/connection"
                ));
                continue;
            }

            connectedResourceIds.add(source.getId());
            connectedResourceIds.add(target.getId());

            if (source.getId().equals(target.getId())
                    || !isValidRelationshipSemantics(
                            source.getResourceType(),
                            rel.getRelationshipType(),
                            target.getResourceType())) {
                findings.add(new CloudResourceGraphValidationFinding(
                        "INVALID_RELATIONSHIP_TYPE",
                        "ERROR",
                        rel.getSourceResourceId(),
                        rel.getTargetResourceId(),
                        rel.getRelationshipType(),
                        "Relationship type " + rel.getRelationshipType()
                                + " is not valid between " + source.getResourceType()
                                + " and " + target.getResourceType()
                ));
            }

            if ("ACTIVE".equals(normalizedLifecycleStatus)
                    && (!"ACTIVE".equals(source.getLifecycleStatus())
                            || !"ACTIVE".equals(target.getLifecycleStatus()))) {
                findings.add(new CloudResourceGraphValidationFinding(
                        "INACTIVE_ENDPOINT",
                        "WARNING",
                        rel.getSourceResourceId(),
                        rel.getTargetResourceId(),
                        rel.getRelationshipType(),
                        "Active graph relationship references a non-ACTIVE endpoint ("
                                + source.getLifecycleStatus() + " -> " + target.getLifecycleStatus() + ")"
                ));
            }
        }

        for (CloudResource node : evaluatedNodes) {
            if (node.getId() != null
                    && !connectedResourceIds.contains(node.getId())
                    && !isStandaloneOrUnattached(node)) {
                findings.add(new CloudResourceGraphValidationFinding(
                        "ORPHAN_RESOURCE",
                        "WARNING",
                        node.getId(),
                        null,
                        null,
                        node.getResourceType() + " resource " + node.getExternalResourceId()
                                + " has no relationships in the graph"
                ));
            }
        }

        Map<String, Integer> countsByFindingType = new LinkedHashMap<>();
        Map<String, Integer> countsBySeverity = new LinkedHashMap<>();
        for (CloudResourceGraphValidationFinding finding : findings) {
            countsByFindingType.merge(finding.findingType(), 1, Integer::sum);
            countsBySeverity.merge(finding.severity(), 1, Integer::sum);
        }

        return new CloudResourceGraphValidationResponse(
                organizationId,
                cloudConnectionId,
                normalizedLifecycleStatus,
                evaluatedNodes.size(),
                relationships.size(),
                findings.size(),
                countsByFindingType,
                countsBySeverity,
                findings
        );
    }

    private boolean isStandaloneOrUnattached(CloudResource resource) {
        String type = resource.getResourceType();
        if ("S3_BUCKET".equals(type) || "VPC".equals(type)) {
            return true;
        }
        Map<String, Object> details = resource.getDetails() == null ? Map.of() : resource.getDetails();
        if ("EBS_VOLUME".equals(type)) {
            Object attached = details.get("attachedInstanceIds");
            return !(attached instanceof Collection<?> col) || col.isEmpty();
        }
        if ("INTERNET_GATEWAY".equals(type)) {
            Object attachedVpcs = details.get("attachedVpcIds");
            return !(attachedVpcs instanceof Collection<?> col) || col.isEmpty();
        }
        if ("SECURITY_GROUP".equals(type)) {
            Object vpcId = details.get("vpcId");
            return !(vpcId instanceof String s) || s.isBlank();
        }
        return false;
    }

    private boolean isValidRelationshipSemantics(
            String sourceType,
            String relationshipType,
            String targetType) {
        if (sourceType == null || relationshipType == null || targetType == null) {
            return false;
        }
        return switch (relationshipType) {
            case CloudResourceRelationshipReconciler.REL_RUNS_IN_VPC ->
                    "EC2_INSTANCE".equals(sourceType) && "VPC".equals(targetType);
            case CloudResourceRelationshipReconciler.REL_LOCATED_IN_SUBNET ->
                    ("EC2_INSTANCE".equals(sourceType)
                            || "NETWORK_INTERFACE".equals(sourceType)
                            || "NAT_GATEWAY".equals(sourceType))
                            && "SUBNET".equals(targetType);
            case CloudResourceRelationshipReconciler.REL_USES_SECURITY_GROUP ->
                    ("EC2_INSTANCE".equals(sourceType) || "NETWORK_INTERFACE".equals(sourceType))
                            && "SECURITY_GROUP".equals(targetType);
            case CloudResourceRelationshipReconciler.REL_BELONGS_TO_VPC ->
                    ("SUBNET".equals(sourceType)
                            || "SECURITY_GROUP".equals(sourceType)
                            || "NETWORK_INTERFACE".equals(sourceType)
                            || "ROUTE_TABLE".equals(sourceType)
                            || "NAT_GATEWAY".equals(sourceType))
                            && "VPC".equals(targetType);
            case CloudResourceRelationshipReconciler.REL_ATTACHED_VOLUME ->
                    "EC2_INSTANCE".equals(sourceType) && "EBS_VOLUME".equals(targetType);
            case CloudResourceRelationshipReconciler.REL_ATTACHED_TO_INSTANCE ->
                    "NETWORK_INTERFACE".equals(sourceType) && "EC2_INSTANCE".equals(targetType);
            case CloudResourceRelationshipReconciler.REL_ASSOCIATED_WITH_SUBNET ->
                    "ROUTE_TABLE".equals(sourceType) && "SUBNET".equals(targetType);
            case CloudResourceRelationshipReconciler.REL_ATTACHED_TO_VPC ->
                    "INTERNET_GATEWAY".equals(sourceType) && "VPC".equals(targetType);
            case CloudResourceRelationshipReconciler.REL_ROUTES_TO_GATEWAY ->
                    "ROUTE_TABLE".equals(sourceType) && "INTERNET_GATEWAY".equals(targetType);
            case CloudResourceRelationshipReconciler.REL_ROUTES_TO_NAT_GATEWAY ->
                    "ROUTE_TABLE".equals(sourceType) && "NAT_GATEWAY".equals(targetType);
            default -> false;
        };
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

    @Override
    @Transactional(readOnly = true)
    public PagedResponse<CloudResourceRelationshipResponse> getOrganizationRelationships(
            UUID userId,
            UUID organizationId,
            UUID cloudConnectionId,
            String relationshipType,
            UUID sourceResourceId,
            UUID targetResourceId,
            int page,
            int size,
            String sortBy,
            String direction) {

        authorizationService.requireMembership(userId, organizationId);

        if (cloudConnectionId != null) {
            cloudConnectionRepository
                    .findByIdAndOrganizationId(cloudConnectionId, organizationId)
                    .orElseThrow(() -> new ResponseStatusException(
                            HttpStatus.NOT_FOUND,
                            "Cloud connection not found"
                    ));
        }

        Pageable pageable = buildRelationshipPageable(page, size, sortBy, direction);
        String normalizedType = normalizeRelationshipType(relationshipType);

        Page<CloudResourceRelationship> resultPage =
                cloudResourceRelationshipRepository.findOrganizationRelationships(
                        organizationId,
                        cloudConnectionId,
                        normalizedType,
                        sourceResourceId,
                        targetResourceId,
                        pageable
                );

        return PagedResponse.fromPage(resultPage, CloudResourceRelationshipResponse::fromEntity);
    }

    @Override
    @Transactional(readOnly = true)
    public PagedResponse<CloudResourceRelationshipResponse> getResourceRelationships(
            UUID userId,
            UUID organizationId,
            UUID resourceId,
            String relationshipType,
            String edgeDirection,
            int page,
            int size,
            String sortBy,
            String direction) {

        authorizationService.requireMembership(userId, organizationId);

        cloudResourceRepository
                .findByIdAndOrganizationId(resourceId, organizationId)
                .orElseThrow(() -> new ResourceNotFoundException("Cloud resource not found"));

        Pageable pageable = buildRelationshipPageable(page, size, sortBy, direction);
        String normalizedType = normalizeRelationshipType(relationshipType);
        String normalizedEdgeDirection = normalizeEdgeDirection(edgeDirection);

        Page<CloudResourceRelationship> resultPage =
                cloudResourceRelationshipRepository.findResourceRelationships(
                        organizationId,
                        resourceId,
                        normalizedType,
                        normalizedEdgeDirection,
                        pageable
                );

        return PagedResponse.fromPage(resultPage, CloudResourceRelationshipResponse::fromEntity);
    }

    private Pageable buildRelationshipPageable(int page, int size, String sortBy, String direction) {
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

        String validatedSortBy = (sortBy == null || sortBy.isBlank()) ? "createdAt" : sortBy.trim();
        if (!ALLOWED_RELATIONSHIP_SORT_FIELDS.contains(validatedSortBy)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid sortBy field");
        }
        Sort.Direction sortDirection = validateDirection(direction);
        return PageRequest.of(page, size, Sort.by(sortDirection, validatedSortBy));
    }

    private String normalizeRelationshipType(String relationshipType) {
        if (relationshipType == null || relationshipType.isBlank()) {
            return null;
        }
        String trimmed = relationshipType.trim().toUpperCase(Locale.ROOT);
        if (trimmed.length() > MAX_FILTER_LENGTH || !trimmed.matches("^[A-Z0-9_]+$")) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid relationshipType filter");
        }
        return trimmed;
    }

    private String normalizeEdgeDirection(String edgeDirection) {
        if (edgeDirection == null || edgeDirection.isBlank()) {
            return "ALL";
        }
        String trimmed = edgeDirection.trim().toUpperCase(Locale.ROOT);
        if (!ALLOWED_EDGE_DIRECTIONS.contains(trimmed)) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Invalid edgeDirection filter; must be ALL, OUTGOING, or INCOMING"
            );
        }
        return trimmed;
    }
}
