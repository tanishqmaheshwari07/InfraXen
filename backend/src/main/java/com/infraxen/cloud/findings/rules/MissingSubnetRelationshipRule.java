package com.infraxen.cloud.findings.rules;

import com.infraxen.cloud.entity.CloudFindingSeverity;
import com.infraxen.cloud.entity.CloudResource;
import com.infraxen.cloud.entity.CloudResourceRelationship;
import com.infraxen.cloud.findings.EvaluatedFinding;
import com.infraxen.cloud.findings.FindingEvaluationContext;
import com.infraxen.cloud.findings.FindingRule;
import com.infraxen.cloud.service.impl.CloudResourceRelationshipReconciler;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

@Component
public class MissingSubnetRelationshipRule implements FindingRule {

    public static final String RULE_ID = "RESOURCE_MISSING_SUBNET_RELATIONSHIP";
    public static final String FINDING_TYPE = "TOPOLOGY_GAP";

    private static final Set<String> SUPPORTED_TYPES = Set.of("EC2_INSTANCE", "NETWORK_INTERFACE");

    @Override
    public String ruleId() {
        return RULE_ID;
    }

    @Override
    public List<EvaluatedFinding> evaluate(FindingEvaluationContext context) {
        if (!context.hasCompletedSync() || context.isSyncRunning()) {
            return List.of();
        }

        List<EvaluatedFinding> findings = new ArrayList<>();
        for (CloudResource resource : context.getActiveResources()) {
            if (resource.getId() == null || !SUPPORTED_TYPES.contains(resource.getResourceType())) {
                continue;
            }

            Map<String, Object> details = resource.getDetails();
            if (details == null || !(details.get("subnetId") instanceof String subnetId) || subnetId.isBlank()) {
                continue;
            }

            String trimmedSubnetId = subnetId.trim();
            if (!hasResolvedSubnetEdge(context, resource.getId(), trimmedSubnetId)) {
                Map<String, Object> evidence = new LinkedHashMap<>();
                evidence.put("resourceType", resource.getResourceType());
                evidence.put("externalResourceId", resource.getExternalResourceId());
                evidence.put("missingSubnetId", trimmedSubnetId);
                evidence.put("expectedRelationshipType", CloudResourceRelationshipReconciler.REL_LOCATED_IN_SUBNET);

                findings.add(new EvaluatedFinding(
                        context.getOrganizationId(),
                        context.getCloudConnectionId(),
                        resource.getId(),
                        RULE_ID,
                        FINDING_TYPE,
                        CloudFindingSeverity.LOW,
                        "Missing subnet relationship for " + resource.getResourceType()
                                + " " + resource.getExternalResourceId(),
                        "Resource " + resource.getExternalResourceId() + " references subnet " + trimmedSubnetId
                                + ", but no active LOCATED_IN_SUBNET relationship to that subnet was resolved in persisted inventory.",
                        evidence
                ));
            }
        }
        return findings;
    }

    private boolean hasResolvedSubnetEdge(
            FindingEvaluationContext context,
            java.util.UUID resourceId,
            String expectedSubnetId) {

        List<CloudResourceRelationship> edges =
                context.outgoingEdges(resourceId, CloudResourceRelationshipReconciler.REL_LOCATED_IN_SUBNET);
        for (CloudResourceRelationship edge : edges) {
            CloudResource target = context.getResourcesById().get(edge.getTargetResourceId());
            if (target != null
                    && "ACTIVE".equals(target.getLifecycleStatus())
                    && expectedSubnetId.equals(target.getExternalResourceId())) {
                return true;
            }
        }
        return false;
    }
}
