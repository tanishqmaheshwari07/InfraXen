package com.infraxen.cloud.dto;

import java.util.List;
import java.util.Map;
import java.util.UUID;

public record CloudResourceGraphValidationResponse(
        UUID organizationId,
        UUID cloudConnectionId,
        String lifecycleStatus,
        int totalNodesEvaluated,
        int totalRelationshipsEvaluated,
        int totalFindings,
        Map<String, Integer> countsByFindingType,
        Map<String, Integer> countsBySeverity,
        List<CloudResourceGraphValidationFinding> findings
) {
}
