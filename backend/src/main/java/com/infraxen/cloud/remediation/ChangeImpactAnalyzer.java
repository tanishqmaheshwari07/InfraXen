package com.infraxen.cloud.remediation;

import com.infraxen.cloud.dto.RemediationImpactResponse;
import com.infraxen.cloud.dto.RemediationImpactResponse.ImpactedResourceItem;
import com.infraxen.cloud.dto.RemediationImpactResponse.RelationshipHop;
import com.infraxen.cloud.entity.CloudFinding;
import com.infraxen.cloud.entity.CloudResource;
import com.infraxen.cloud.entity.CloudResourceRelationship;
import org.springframework.stereotype.Component;

import java.time.OffsetDateTime;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

@Component
public class ChangeImpactAnalyzer {

    public static final int DEFAULT_MAX_DEPTH = 2;
    public static final int MIN_ALLOWED_DEPTH = 1;
    public static final int MAX_ALLOWED_DEPTH = 4;
    public static final int MAX_AFFECTED_RESOURCES = 100;

    private static final Set<String> SHARED_INFRASTRUCTURE_TYPES = Set.of(
            "VPC",
            "SUBNET",
            "ROUTE_TABLE",
            "INTERNET_GATEWAY",
            "NAT_GATEWAY",
            "SECURITY_GROUP"
    );

    private static final Set<String> WORKLOAD_TYPES = Set.of(
            "EC2_INSTANCE",
            "NETWORK_INTERFACE"
    );

    private static final Set<String> TYPES_EXPECTING_NETWORK_EDGES = Set.of(
            "EC2_INSTANCE",
            "SUBNET",
            "SECURITY_GROUP",
            "NETWORK_INTERFACE",
            "ROUTE_TABLE",
            "INTERNET_GATEWAY",
            "NAT_GATEWAY"
    );

    public RemediationImpactResponse analyze(
            CloudFinding finding,
            CloudResource targetResource,
            List<CloudResource> connectionResources,
            List<CloudResourceRelationship> connectionRelationships,
            int requestedMaxDepth,
            OffsetDateTime analyzedAt) {

        if (finding == null) {
            throw new IllegalArgumentException("finding must not be null");
        }

        int boundedDepth = Math.max(MIN_ALLOWED_DEPTH, Math.min(MAX_ALLOWED_DEPTH, requestedMaxDepth));
        OffsetDateTime timestamp = analyzedAt != null ? analyzedAt : OffsetDateTime.now();
        List<String> warnings = new ArrayList<>();

        if (finding.getResourceId() == null) {
            warnings.add("Finding is connection-scoped and has no target resourceId; relationship traversal could not be performed.");
            return emptyResponse(
                    finding,
                    null,
                    timestamp,
                    boundedDepth,
                    ImpactLevel.UNKNOWN,
                    "Insufficient resource context: connection-level finding has no target resource.",
                    AnalysisCompleteness.INCOMPLETE,
                    warnings
            );
        }

        if (targetResource == null) {
            warnings.add("Target resource " + finding.getResourceId() + " was not found in discovered inventory.");
            return emptyResponse(
                    finding,
                    null,
                    timestamp,
                    boundedDepth,
                    ImpactLevel.UNKNOWN,
                    "Target resource is missing from current inventory; impact cannot be estimated.",
                    AnalysisCompleteness.INCOMPLETE,
                    warnings
            );
        }

        if (!finding.getCloudConnectionId().equals(targetResource.getCloudConnectionId())) {
            warnings.add("Target resource belongs to a different cloud connection scope.");
            return emptyResponse(
                    finding,
                    targetResource,
                    timestamp,
                    boundedDepth,
                    ImpactLevel.UNKNOWN,
                    "Cross-connection target mismatch prevents impact analysis.",
                    AnalysisCompleteness.INCOMPLETE,
                    warnings
            );
        }

        return analyzeResource(
                finding.getOrganizationId(),
                finding.getCloudConnectionId(),
                targetResource,
                connectionResources,
                connectionRelationships,
                boundedDepth,
                timestamp,
                finding.getId(),
                finding.getRuleId()
        );
    }

    public RemediationImpactResponse analyzeResource(
            UUID organizationId,
            UUID cloudConnectionId,
            CloudResource targetResource,
            List<CloudResource> connectionResources,
            List<CloudResourceRelationship> connectionRelationships,
            int requestedMaxDepth,
            OffsetDateTime analyzedAt,
            UUID findingId,
            String ruleId) {

        if (organizationId == null || cloudConnectionId == null) {
            throw new IllegalArgumentException("organizationId and cloudConnectionId must not be null");
        }

        int boundedDepth = Math.max(MIN_ALLOWED_DEPTH, Math.min(MAX_ALLOWED_DEPTH, requestedMaxDepth));
        OffsetDateTime timestamp = analyzedAt != null ? analyzedAt : OffsetDateTime.now();
        List<String> warnings = new ArrayList<>();

        if (targetResource == null) {
            warnings.add("Target resource was not found in discovered inventory.");
            return new RemediationImpactResponse(
                    findingId, ruleId, null, cloudConnectionId,
                    null, null, null, timestamp, boundedDepth, 0, 0,
                    List.of(), List.of(), Map.of(), ImpactLevel.UNKNOWN,
                    "Target resource is missing from current inventory; impact cannot be estimated.",
                    AnalysisCompleteness.INCOMPLETE, false, List.copyOf(warnings), false
            );
        }

        if (!cloudConnectionId.equals(targetResource.getCloudConnectionId())) {
            warnings.add("Target resource belongs to a different cloud connection scope.");
            return new RemediationImpactResponse(
                    findingId, ruleId, targetResource.getId(), cloudConnectionId,
                    targetResource.getResourceName(), safeType(targetResource.getResourceType()),
                    targetResource.getExternalResourceId(), timestamp, boundedDepth, 0, 0,
                    List.of(), List.of(), Map.of(), ImpactLevel.UNKNOWN,
                    "Cross-connection target mismatch prevents impact analysis.",
                    AnalysisCompleteness.INCOMPLETE, false, List.copyOf(warnings), false
            );
        }

        Map<UUID, CloudResource> resourcesById = new HashMap<>();
        resourcesById.put(targetResource.getId(), targetResource);
        if (connectionResources != null) {
            for (CloudResource res : connectionResources) {
                if (res != null
                        && res.getId() != null
                        && cloudConnectionId.equals(res.getCloudConnectionId())) {
                    resourcesById.putIfAbsent(res.getId(), res);
                }
            }
        }

        Map<UUID, List<AdjacentEdge>> adjacency = new HashMap<>();
        if (connectionRelationships != null) {
            for (CloudResourceRelationship rel : connectionRelationships) {
                if (rel == null
                        || rel.getSourceResourceId() == null
                        || rel.getTargetResourceId() == null
                        || !organizationId.equals(rel.getOrganizationId())
                        || !cloudConnectionId.equals(rel.getCloudConnectionId())) {
                    continue;
                }
                UUID src = rel.getSourceResourceId();
                UUID dst = rel.getTargetResourceId();
                String relType = rel.getRelationshipType() == null ? "RELATED_TO" : rel.getRelationshipType();

                adjacency.computeIfAbsent(src, k -> new ArrayList<>())
                        .add(new AdjacentEdge(dst, new RelationshipHop(src, dst, relType, "OUTGOING")));
                if (!src.equals(dst)) {
                    adjacency.computeIfAbsent(dst, k -> new ArrayList<>())
                            .add(new AdjacentEdge(src, new RelationshipHop(src, dst, relType, "INCOMING")));
                }
            }
        }

        for (List<AdjacentEdge> edges : adjacency.values()) {
            edges.sort(Comparator
                    .comparing((AdjacentEdge e) -> e.hop().relationshipType())
                    .thenComparing(e -> e.hop().direction())
                    .thenComparing(e -> e.neighborId().toString()));
        }

        List<ImpactedResourceItem> direct = new ArrayList<>();
        List<ImpactedResourceItem> indirect = new ArrayList<>();
        Map<String, Long> countsByType = new LinkedHashMap<>();

        Set<UUID> visited = new HashSet<>();
        visited.add(targetResource.getId());

        Deque<TraversalNode> queue = new ArrayDeque<>();
        queue.add(new TraversalNode(targetResource.getId(), 0, List.of()));

        int maxDepthReached = 0;
        boolean truncated = false;
        boolean missingLinkedResource = false;

        while (!queue.isEmpty()) {
            TraversalNode current = queue.poll();
            if (current.distance() >= boundedDepth) {
                continue;
            }

            List<AdjacentEdge> neighbors = adjacency.getOrDefault(current.resourceId(), List.of());
            for (AdjacentEdge edge : neighbors) {
                UUID nextId = edge.neighborId();
                if (!visited.add(nextId)) {
                    continue;
                }

                CloudResource nextResource = resourcesById.get(nextId);
                if (nextResource == null) {
                    missingLinkedResource = true;
                    continue;
                }

                if (direct.size() + indirect.size() >= MAX_AFFECTED_RESOURCES) {
                    truncated = true;
                    break;
                }

                int nextDistance = current.distance() + 1;
                maxDepthReached = Math.max(maxDepthReached, nextDistance);

                List<RelationshipHop> nextPath = new ArrayList<>(current.path().size() + 1);
                nextPath.addAll(current.path());
                nextPath.add(edge.hop());

                String type = safeType(nextResource.getResourceType());
                ImpactedResourceItem item = new ImpactedResourceItem(
                        nextResource.getId(),
                        nextResource.getExternalResourceId(),
                        nextResource.getResourceName(),
                        type,
                        nextResource.getLifecycleStatus(),
                        nextDistance,
                        List.copyOf(nextPath)
                );

                if (nextDistance == 1) {
                    direct.add(item);
                } else {
                    indirect.add(item);
                }
                countsByType.merge(type, 1L, Long::sum);

                if (nextDistance < boundedDepth) {
                    queue.add(new TraversalNode(nextId, nextDistance, nextPath));
                }
            }

            if (truncated) {
                break;
            }
        }

        AnalysisCompleteness completeness = AnalysisCompleteness.COMPLETE;
        if (truncated) {
            completeness = AnalysisCompleteness.PARTIAL;
            warnings.add("Impact traversal reached the cap of " + MAX_AFFECTED_RESOURCES
                    + " potentially affected resources; additional indirect dependencies may exist.");
        }
        if (missingLinkedResource) {
            completeness = AnalysisCompleteness.PARTIAL;
            warnings.add("One or more referenced relationship targets were absent from connection inventory.");
        }
        if (!"ACTIVE".equals(targetResource.getLifecycleStatus())) {
            completeness = AnalysisCompleteness.PARTIAL;
            warnings.add("Target resource lifecycle status is " + targetResource.getLifecycleStatus()
                    + "; relationship graph may reflect historical or stale state.");
        }
        if (direct.isEmpty() && TYPES_EXPECTING_NETWORK_EDGES.contains(safeType(targetResource.getResourceType()))) {
            completeness = AnalysisCompleteness.PARTIAL;
            warnings.add("No persisted relationships were found for this "
                    + safeType(targetResource.getResourceType())
                    + "; discovery coverage or relationship reconciliation may be incomplete.");
        }

        ClassificationResult classification = classify(targetResource, direct, indirect, completeness);

        if (!direct.isEmpty() || !indirect.isEmpty()) {
            warnings.add("Bidirectional graph traversal estimates potential blast radius across connected resources; edge direction (INCOMING/OUTGOING) does not guarantee runtime dependency.");
            boolean touchesSharedHub = SHARED_INFRASTRUCTURE_TYPES.contains(safeType(targetResource.getResourceType()))
                    || direct.stream().anyMatch(item -> SHARED_INFRASTRUCTURE_TYPES.contains(item.resourceType()))
                    || indirect.stream().anyMatch(item -> SHARED_INFRASTRUCTURE_TYPES.contains(item.resourceType()));
            if (touchesSharedHub) {
                warnings.add("Shared VPC, subnet, route table, gateway, or security group edges represent potential shared blast radius rather than exclusive dependency.");
            }
        }

        warnings.add("Impact analysis is a deterministic estimate from persisted graph relationships and does not guarantee AWS runtime behavior.");

        return new RemediationImpactResponse(
                findingId,
                ruleId,
                targetResource.getId(),
                cloudConnectionId,
                targetResource.getResourceName(),
                safeType(targetResource.getResourceType()),
                targetResource.getExternalResourceId(),
                timestamp,
                boundedDepth,
                maxDepthReached,
                direct.size() + indirect.size(),
                List.copyOf(direct),
                List.copyOf(indirect),
                Map.copyOf(countsByType),
                classification.level(),
                classification.reason(),
                completeness,
                truncated,
                List.copyOf(warnings),
                false
        );
    }

    private ClassificationResult classify(
            CloudResource targetResource,
            List<ImpactedResourceItem> direct,
            List<ImpactedResourceItem> indirect,
            AnalysisCompleteness completeness) {

        int total = direct.size() + indirect.size();
        String targetType = safeType(targetResource.getResourceType());

        if (total == 0 && completeness != AnalysisCompleteness.COMPLETE) {
            return new ClassificationResult(
                    ImpactLevel.UNKNOWN,
                    "No persisted relationships were found and graph completeness is "
                            + completeness.name() + "."
            );
        }

        boolean touchesSharedInfra = false;
        boolean hasConnectedWorkload = false;
        for (ImpactedResourceItem item : direct) {
            if (SHARED_INFRASTRUCTURE_TYPES.contains(item.resourceType())) {
                touchesSharedInfra = true;
            }
            if (WORKLOAD_TYPES.contains(item.resourceType())) {
                hasConnectedWorkload = true;
            }
        }
        for (ImpactedResourceItem item : indirect) {
            if (SHARED_INFRASTRUCTURE_TYPES.contains(item.resourceType())) {
                touchesSharedInfra = true;
            }
            if (WORKLOAD_TYPES.contains(item.resourceType())) {
                hasConnectedWorkload = true;
            }
        }

        if ((SHARED_INFRASTRUCTURE_TYPES.contains(targetType) && hasConnectedWorkload)
                || total >= 6) {
            return new ClassificationResult(
                    ImpactLevel.HIGH,
                    "Potentially affects " + total + " connected resource(s), including shared networking or multiple dependent workloads."
            );
        }

        if (total >= 2 || !indirect.isEmpty() || touchesSharedInfra) {
            return new ClassificationResult(
                    ImpactLevel.MODERATE,
                    "Potentially affects " + direct.size() + " direct and " + indirect.size()
                            + " indirect connected resource(s)."
            );
        }

        return new ClassificationResult(
                ImpactLevel.LOW,
                total == 0
                        ? "Target resource is isolated with 0 persisted graph dependencies."
                        : "Limited to 1 direct relationship in persisted inventory."
        );
    }

    private RemediationImpactResponse emptyResponse(
            CloudFinding finding,
            CloudResource targetResource,
            OffsetDateTime timestamp,
            int boundedDepth,
            ImpactLevel level,
            String reason,
            AnalysisCompleteness completeness,
            List<String> warnings) {

        return new RemediationImpactResponse(
                finding.getId(),
                finding.getRuleId(),
                finding.getResourceId(),
                finding.getCloudConnectionId(),
                targetResource != null ? targetResource.getResourceName() : null,
                targetResource != null ? safeType(targetResource.getResourceType()) : null,
                targetResource != null ? targetResource.getExternalResourceId() : null,
                timestamp,
                boundedDepth,
                0,
                0,
                List.of(),
                List.of(),
                Map.of(),
                level,
                reason,
                completeness,
                false,
                List.copyOf(warnings),
                false
        );
    }

    private String safeType(String resourceType) {
        return resourceType == null || resourceType.isBlank() ? "UNKNOWN" : resourceType.trim();
    }

    private record AdjacentEdge(UUID neighborId, RelationshipHop hop) {
    }

    private record TraversalNode(UUID resourceId, int distance, List<RelationshipHop> path) {
    }

    private record ClassificationResult(ImpactLevel level, String reason) {
    }
}
