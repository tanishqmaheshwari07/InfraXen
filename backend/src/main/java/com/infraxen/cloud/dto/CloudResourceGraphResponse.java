package com.infraxen.cloud.dto;

import java.util.List;
import java.util.UUID;

public record CloudResourceGraphResponse(
        UUID organizationId,
        UUID cloudConnectionId,
        int nodeCount,
        int edgeCount,
        boolean truncated,
        List<CloudResourceGraphNodeResponse> nodes,
        List<CloudResourceGraphEdgeResponse> edges
) {
}
