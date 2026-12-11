package com.infraxen.cloud.findings;

import com.infraxen.cloud.entity.CloudConnection;
import com.infraxen.cloud.entity.CloudResource;
import com.infraxen.cloud.entity.CloudResourceRelationship;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public class FindingEvaluationContext {

    private final CloudConnection connection;
    private final OffsetDateTime evaluatedAt;
    private final List<CloudResource> allResources;
    private final List<CloudResource> activeResources;
    private final Map<UUID, CloudResource> resourcesById;
    private final List<CloudResourceRelationship> relationships;
    private final Map<UUID, List<CloudResourceRelationship>> outgoingByResourceId;
    private final Map<UUID, List<CloudResourceRelationship>> incomingByResourceId;

    public FindingEvaluationContext(
            CloudConnection connection,
            List<CloudResource> resources,
            List<CloudResourceRelationship> relationships,
            OffsetDateTime evaluatedAt) {

        this.connection = connection;
        this.evaluatedAt = evaluatedAt == null ? OffsetDateTime.now() : evaluatedAt;
        this.allResources = resources == null ? List.of() : List.copyOf(resources);
        this.relationships = relationships == null ? List.of() : List.copyOf(relationships);

        List<CloudResource> active = new ArrayList<>();
        Map<UUID, CloudResource> byId = new HashMap<>();
        for (CloudResource resource : this.allResources) {
            if (resource.getId() != null) {
                byId.put(resource.getId(), resource);
            }
            if ("ACTIVE".equals(resource.getLifecycleStatus())) {
                active.add(resource);
            }
        }
        this.activeResources = Collections.unmodifiableList(active);
        this.resourcesById = Collections.unmodifiableMap(byId);

        Map<UUID, List<CloudResourceRelationship>> outgoing = new HashMap<>();
        Map<UUID, List<CloudResourceRelationship>> incoming = new HashMap<>();
        for (CloudResourceRelationship rel : this.relationships) {
            outgoing.computeIfAbsent(rel.getSourceResourceId(), k -> new ArrayList<>()).add(rel);
            incoming.computeIfAbsent(rel.getTargetResourceId(), k -> new ArrayList<>()).add(rel);
        }
        this.outgoingByResourceId = Collections.unmodifiableMap(outgoing);
        this.incomingByResourceId = Collections.unmodifiableMap(incoming);
    }

    public CloudConnection getConnection() {
        return connection;
    }

    public UUID getOrganizationId() {
        return connection.getOrganizationId();
    }

    public UUID getCloudConnectionId() {
        return connection.getId();
    }

    public OffsetDateTime getEvaluatedAt() {
        return evaluatedAt;
    }

    public List<CloudResource> getAllResources() {
        return allResources;
    }

    public List<CloudResource> getActiveResources() {
        return activeResources;
    }

    public Map<UUID, CloudResource> getResourcesById() {
        return resourcesById;
    }

    public List<CloudResourceRelationship> getRelationships() {
        return relationships;
    }

    public boolean isSyncRunning() {
        String syncStatus = connection.getSyncStatus();
        return "IN_PROGRESS".equals(syncStatus) || "QUEUED".equals(syncStatus);
    }

    public boolean hasCompletedSync() {
        return connection.getLastSuccessfulSyncAt() != null;
    }

    public List<CloudResourceRelationship> outgoingEdges(UUID resourceId, String relationshipType) {
        if (resourceId == null) {
            return List.of();
        }
        List<CloudResourceRelationship> edges = outgoingByResourceId.getOrDefault(resourceId, List.of());
        if (relationshipType == null) {
            return edges;
        }
        return edges.stream()
                .filter(edge -> relationshipType.equals(edge.getRelationshipType()))
                .toList();
    }

    public List<CloudResourceRelationship> incomingEdges(UUID resourceId, String relationshipType) {
        if (resourceId == null) {
            return List.of();
        }
        List<CloudResourceRelationship> edges = incomingByResourceId.getOrDefault(resourceId, List.of());
        if (relationshipType == null) {
            return edges;
        }
        return edges.stream()
                .filter(edge -> relationshipType.equals(edge.getRelationshipType()))
                .toList();
    }

    public boolean hasOutgoingEdge(UUID resourceId, String relationshipType) {
        return !outgoingEdges(resourceId, relationshipType).isEmpty();
    }

    public boolean hasIncomingEdge(UUID resourceId, String relationshipType) {
        return !incomingEdges(resourceId, relationshipType).isEmpty();
    }
}
