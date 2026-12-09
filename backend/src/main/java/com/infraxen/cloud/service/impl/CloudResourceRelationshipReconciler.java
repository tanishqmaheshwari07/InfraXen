package com.infraxen.cloud.service.impl;

import com.infraxen.cloud.entity.CloudResource;
import com.infraxen.cloud.entity.CloudResourceRelationship;
import com.infraxen.cloud.repository.CloudResourceRelationshipRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

@Component
@RequiredArgsConstructor
public class CloudResourceRelationshipReconciler {

    public static final String REL_RUNS_IN_VPC = "RUNS_IN_VPC";
    public static final String REL_LOCATED_IN_SUBNET = "LOCATED_IN_SUBNET";
    public static final String REL_USES_SECURITY_GROUP = "USES_SECURITY_GROUP";
    public static final String REL_BELONGS_TO_VPC = "BELONGS_TO_VPC";
    public static final String REL_ATTACHED_VOLUME = "ATTACHED_VOLUME";
    public static final String REL_ATTACHED_TO_INSTANCE = "ATTACHED_TO_INSTANCE";
    public static final String REL_ASSOCIATED_WITH_SUBNET = "ASSOCIATED_WITH_SUBNET";
    public static final String REL_ATTACHED_TO_VPC = "ATTACHED_TO_VPC";
    public static final String REL_ROUTES_TO_GATEWAY = "ROUTES_TO_GATEWAY";
    public static final String REL_ROUTES_TO_NAT_GATEWAY = "ROUTES_TO_NAT_GATEWAY";

    private final CloudResourceRelationshipRepository relationshipRepository;

    private record EdgeKey(
            UUID sourceResourceId,
            UUID targetResourceId,
            String relationshipType
    ) {
    }

    public void reconcileForConnection(
            UUID organizationId,
            UUID connectionId,
            List<CloudResource> connectionResources) {

        if (organizationId == null || connectionId == null) {
            return;
        }

        Map<String, CloudResource> activeVpcsByExternalId = new HashMap<>();
        Map<String, CloudResource> activeSubnetsByExternalId = new HashMap<>();
        Map<String, CloudResource> activeSecurityGroupsByExternalId = new HashMap<>();
        Map<String, CloudResource> activeInstancesByExternalId = new HashMap<>();
        Map<String, CloudResource> activeIgwsByExternalId = new HashMap<>();
        Map<String, CloudResource> activeNatsByExternalId = new HashMap<>();
        List<CloudResource> activeResources = new ArrayList<>();

        for (CloudResource resource : connectionResources) {
            if (resource.getId() == null || !connectionId.equals(resource.getCloudConnectionId())) {
                continue;
            }
            if (!"ACTIVE".equals(resource.getLifecycleStatus())) {
                continue;
            }
            activeResources.add(resource);

            switch (resource.getResourceType()) {
                case "VPC" -> activeVpcsByExternalId.put(resource.getExternalResourceId(), resource);
                case "SUBNET" -> activeSubnetsByExternalId.put(resource.getExternalResourceId(), resource);
                case "SECURITY_GROUP" -> activeSecurityGroupsByExternalId.put(resource.getExternalResourceId(), resource);
                case "EC2_INSTANCE" -> activeInstancesByExternalId.put(resource.getExternalResourceId(), resource);
                case "INTERNET_GATEWAY" -> activeIgwsByExternalId.put(resource.getExternalResourceId(), resource);
                case "NAT_GATEWAY" -> activeNatsByExternalId.put(resource.getExternalResourceId(), resource);
                default -> { }
            }
        }

        Map<EdgeKey, Map<String, Object>> desiredEdges = new LinkedHashMap<>();

        for (CloudResource resource : activeResources) {
            Map<String, Object> details = resource.getDetails() == null
                    ? Map.of()
                    : resource.getDetails();

            switch (resource.getResourceType()) {
                case "EC2_INSTANCE" -> {
                    addSingleTargetEdge(desiredEdges, resource, activeVpcsByExternalId,
                            details.get("vpcId"), REL_RUNS_IN_VPC, "vpcId");
                    addSingleTargetEdge(desiredEdges, resource, activeSubnetsByExternalId,
                            details.get("subnetId"), REL_LOCATED_IN_SUBNET, "subnetId");
                    addCollectionTargetEdges(desiredEdges, resource, activeSecurityGroupsByExternalId,
                            details.get("securityGroupIds"), REL_USES_SECURITY_GROUP, "securityGroupId");
                }
                case "SUBNET" -> addSingleTargetEdge(desiredEdges, resource, activeVpcsByExternalId,
                        details.get("vpcId"), REL_BELONGS_TO_VPC, "vpcId");
                case "SECURITY_GROUP" -> addSingleTargetEdge(desiredEdges, resource, activeVpcsByExternalId,
                        details.get("vpcId"), REL_BELONGS_TO_VPC, "vpcId");
                case "EBS_VOLUME" -> {
                    Object attachedObj = details.get("attachedInstanceIds");
                    if (attachedObj instanceof Collection<?> attachedIds) {
                        for (Object idObj : attachedIds) {
                            if (idObj instanceof String instanceId && !instanceId.isBlank()) {
                                CloudResource sourceInstance = activeInstancesByExternalId.get(instanceId.trim());
                                if (sourceInstance != null && !sourceInstance.getId().equals(resource.getId())) {
                                    desiredEdges.put(
                                            new EdgeKey(sourceInstance.getId(), resource.getId(), REL_ATTACHED_VOLUME),
                                            Map.of("volumeId", resource.getExternalResourceId())
                                    );
                                }
                            }
                        }
                    }
                }
                case "NETWORK_INTERFACE" -> {
                    addSingleTargetEdge(desiredEdges, resource, activeInstancesByExternalId,
                            details.get("attachedInstanceId"), REL_ATTACHED_TO_INSTANCE, "instanceId");
                    addSingleTargetEdge(desiredEdges, resource, activeSubnetsByExternalId,
                            details.get("subnetId"), REL_LOCATED_IN_SUBNET, "subnetId");
                    addSingleTargetEdge(desiredEdges, resource, activeVpcsByExternalId,
                            details.get("vpcId"), REL_BELONGS_TO_VPC, "vpcId");
                    addCollectionTargetEdges(desiredEdges, resource, activeSecurityGroupsByExternalId,
                            details.get("securityGroupIds"), REL_USES_SECURITY_GROUP, "securityGroupId");
                }
                case "ROUTE_TABLE" -> {
                    addSingleTargetEdge(desiredEdges, resource, activeVpcsByExternalId,
                            details.get("vpcId"), REL_BELONGS_TO_VPC, "vpcId");
                    addCollectionTargetEdges(desiredEdges, resource, activeSubnetsByExternalId,
                            details.get("associatedSubnetIds"), REL_ASSOCIATED_WITH_SUBNET, "subnetId");
                    extractRouteTargetEdges(desiredEdges, resource, details.get("routes"),
                            activeIgwsByExternalId, activeNatsByExternalId);
                }
                case "INTERNET_GATEWAY" -> addCollectionTargetEdges(desiredEdges, resource, activeVpcsByExternalId,
                        details.get("attachedVpcIds"), REL_ATTACHED_TO_VPC, "vpcId");
                case "NAT_GATEWAY" -> {
                    addSingleTargetEdge(desiredEdges, resource, activeVpcsByExternalId,
                            details.get("vpcId"), REL_BELONGS_TO_VPC, "vpcId");
                    addSingleTargetEdge(desiredEdges, resource, activeSubnetsByExternalId,
                            details.get("subnetId"), REL_LOCATED_IN_SUBNET, "subnetId");
                }
                default -> { }
            }
        }

        List<CloudResourceRelationship> existingEdges =
                relationshipRepository.findAllByOrganizationIdAndCloudConnectionId(organizationId, connectionId);

        Map<EdgeKey, CloudResourceRelationship> existingByKey = new HashMap<>();
        List<CloudResourceRelationship> toDelete = new ArrayList<>();

        for (CloudResourceRelationship existing : existingEdges) {
            EdgeKey key = new EdgeKey(
                    existing.getSourceResourceId(),
                    existing.getTargetResourceId(),
                    existing.getRelationshipType()
            );
            if (!desiredEdges.containsKey(key)) {
                toDelete.add(existing);
            } else {
                existingByKey.put(key, existing);
            }
        }

        if (!toDelete.isEmpty()) {
            relationshipRepository.deleteAll(toDelete);
        }

        List<CloudResourceRelationship> toSave = new ArrayList<>();
        for (Map.Entry<EdgeKey, Map<String, Object>> entry : desiredEdges.entrySet()) {
            EdgeKey key = entry.getKey();
            Map<String, Object> metadata = entry.getValue();

            CloudResourceRelationship existing = existingByKey.get(key);
            if (existing != null) {
                if (!Objects.equals(existing.getMetadata(), metadata)) {
                    existing.setMetadata(metadata);
                    toSave.add(existing);
                }
            } else {
                CloudResourceRelationship relationship = new CloudResourceRelationship();
                relationship.setOrganizationId(organizationId);
                relationship.setCloudConnectionId(connectionId);
                relationship.setSourceResourceId(key.sourceResourceId());
                relationship.setTargetResourceId(key.targetResourceId());
                relationship.setRelationshipType(key.relationshipType());
                relationship.setMetadata(metadata);
                toSave.add(relationship);
            }
        }

        if (!toSave.isEmpty()) {
            relationshipRepository.saveAll(toSave);
        }
    }

    private void addSingleTargetEdge(
            Map<EdgeKey, Map<String, Object>> desiredEdges,
            CloudResource source,
            Map<String, CloudResource> targetsByExternalId,
            Object externalIdObj,
            String relationshipType,
            String metadataKey) {

        if (externalIdObj instanceof String externalId && !externalId.isBlank()) {
            String trimmed = externalId.trim();
            CloudResource target = targetsByExternalId.get(trimmed);
            if (target != null && !source.getId().equals(target.getId())) {
                desiredEdges.put(
                        new EdgeKey(source.getId(), target.getId(), relationshipType),
                        Map.of(metadataKey, trimmed)
                );
            }
        }
    }

    private void addCollectionTargetEdges(
            Map<EdgeKey, Map<String, Object>> desiredEdges,
            CloudResource source,
            Map<String, CloudResource> targetsByExternalId,
            Object collectionObj,
            String relationshipType,
            String metadataKey) {

        if (collectionObj instanceof Collection<?> items) {
            for (Object item : items) {
                addSingleTargetEdge(desiredEdges, source, targetsByExternalId, item, relationshipType, metadataKey);
            }
        }
    }

    private void extractRouteTargetEdges(
            Map<EdgeKey, Map<String, Object>> desiredEdges,
            CloudResource routeTable,
            Object routesObj,
            Map<String, CloudResource> activeIgwsByExternalId,
            Map<String, CloudResource> activeNatsByExternalId) {

        if (!(routesObj instanceof Collection<?> routes)) {
            return;
        }
        for (Object routeObj : routes) {
            if (!(routeObj instanceof Map<?, ?> routeMap)) {
                continue;
            }
            addSingleTargetEdge(desiredEdges, routeTable, activeIgwsByExternalId,
                    routeMap.get("gatewayId"), REL_ROUTES_TO_GATEWAY, "gatewayId");
            addSingleTargetEdge(desiredEdges, routeTable, activeNatsByExternalId,
                    routeMap.get("natGatewayId"), REL_ROUTES_TO_NAT_GATEWAY, "natGatewayId");
        }
    }
}
