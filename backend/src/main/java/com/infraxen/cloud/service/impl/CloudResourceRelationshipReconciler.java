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
    public static final String REL_ATTACHED_VOLUME = "ATTACHED_VOLUME";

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
        Map<String, CloudResource> activeInstancesByExternalId = new HashMap<>();
        List<CloudResource> activeResources = new ArrayList<>();

        for (CloudResource resource : connectionResources) {
            if (resource.getId() == null || !connectionId.equals(resource.getCloudConnectionId())) {
                continue;
            }
            if (!"ACTIVE".equals(resource.getLifecycleStatus())) {
                continue;
            }
            activeResources.add(resource);

            if ("VPC".equals(resource.getResourceType())) {
                activeVpcsByExternalId.put(resource.getExternalResourceId(), resource);
            } else if ("EC2_INSTANCE".equals(resource.getResourceType())) {
                activeInstancesByExternalId.put(resource.getExternalResourceId(), resource);
            }
        }

        Map<EdgeKey, Map<String, Object>> desiredEdges = new LinkedHashMap<>();

        for (CloudResource resource : activeResources) {
            Map<String, Object> details = resource.getDetails() == null
                    ? Map.of()
                    : resource.getDetails();

            if ("EC2_INSTANCE".equals(resource.getResourceType())) {
                Object vpcIdObj = details.get("vpcId");
                if (vpcIdObj instanceof String vpcId && !vpcId.isBlank()) {
                    CloudResource targetVpc = activeVpcsByExternalId.get(vpcId.trim());
                    if (targetVpc != null && !resource.getId().equals(targetVpc.getId())) {
                        desiredEdges.put(
                                new EdgeKey(resource.getId(), targetVpc.getId(), REL_RUNS_IN_VPC),
                                Map.of("vpcId", vpcId.trim())
                        );
                    }
                }
            } else if ("EBS_VOLUME".equals(resource.getResourceType())) {
                Object attachedObj = details.get("attachedInstanceIds");
                if (attachedObj instanceof Collection<?> attachedIds) {
                    for (Object idObj : attachedIds) {
                        if (idObj instanceof String instanceId && !instanceId.isBlank()) {
                            CloudResource sourceInstance = activeInstancesByExternalId.get(instanceId.trim());
                            if (sourceInstance != null && !sourceInstance.getId().equals(resource.getId())) {
                                Map<String, Object> edgeMetadata = new LinkedHashMap<>();
                                edgeMetadata.put("volumeId", resource.getExternalResourceId());
                                desiredEdges.put(
                                        new EdgeKey(sourceInstance.getId(), resource.getId(), REL_ATTACHED_VOLUME),
                                        edgeMetadata
                                );
                            }
                        }
                    }
                }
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
}
