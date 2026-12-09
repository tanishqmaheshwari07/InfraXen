package com.infraxen.cloud.dto;

import java.util.List;
import java.util.Map;
import java.util.UUID;

public record CloudResourceGraphResponse(
        UUID organizationId,
        UUID cloudConnectionId,
        String lifecycleFilter,
        int nodeCount,
        int edgeCount,
        boolean truncated,
        Map<String, Integer> countsByResourceType,
        Map<String, Integer> countsByLifecycleStatus,
        List<CloudResourceGraphNodeResponse> nodes,
        List<CloudResourceGraphEdgeResponse> edges
) {

    public CloudResourceGraphResponse(
            UUID organizationId,
            UUID cloudConnectionId,
            int nodeCount,
            int edgeCount,
            boolean truncated,
            List<CloudResourceGraphNodeResponse> nodes,
            List<CloudResourceGraphEdgeResponse> edges) {
        this(organizationId, cloudConnectionId, "ACTIVE", nodeCount, edgeCount, truncated,
                Map.of(), Map.of(), nodes, edges);
    }
}
