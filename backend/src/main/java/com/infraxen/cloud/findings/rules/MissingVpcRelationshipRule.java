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
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Component
public class MissingVpcRelationshipRule implements FindingRule {

    public static final String RULE_ID = "RESOURCE_MISSING_VPC_RELATIONSHIP";
    public static final String FINDING_TYPE = "TOPOLOGY_GAP";

    private static final Map<String, String> EXPECTED_VPC_EDGE_BY_TYPE = Map.of(
            "EC2_INSTANCE", CloudResourceRelationshipReconciler.REL_RUNS_IN_VPC,
            "SUBNET", CloudResourceRelationshipReconciler.REL_BELONGS_TO_VPC,
            "SECURITY_GROUP", CloudResourceRelationshipReconciler.REL_BELONGS_TO_VPC,
            "NETWORK_INTERFACE", CloudResourceRelationshipReconciler.REL_BELONGS_TO_VPC,
            "ROUTE_TABLE", CloudResourceRelationshipReconciler.REL_BELONGS_TO_VPC,
            "NAT_GATEWAY", CloudResourceRelationshipReconciler.REL_BELONGS_TO_VPC
    );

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
            if (resource.getId() == null) {
                continue;
            }
            Map<String, Object> details = resource.getDetails();
            if (details == null) {
                continue;
            }

            if ("INTERNET_GATEWAY".equals(resource.getResourceType())) {
                evaluateInternetGateway(context, resource, details, findings);
                continue;
            }

            String expectedRelType = EXPECTED_VPC_EDGE_BY_TYPE.get(resource.getResourceType());
            if (expectedRelType == null) {
                continue;
            }

            Object vpcObj = details.get("vpcId");
            if (!(vpcObj instanceof String vpcId) || vpcId.isBlank()) {
                continue;
            }

            String trimmedVpcId = vpcId.trim();
            if (!hasResolvedVpcEdge(context, resource.getId(), expectedRelType, trimmedVpcId)) {
                findings.add(buildFinding(context, resource, trimmedVpcId, expectedRelType));
            }
        }
        return findings;
    }

    private void evaluateInternetGateway(
            FindingEvaluationContext context,
            CloudResource igw,
            Map<String, Object> details,
            List<EvaluatedFinding> findings) {

        if (!(details.get("attachedVpcIds") instanceof Collection<?> attachedVpcs)) {
            return;
        }
        for (Object vpcObj : attachedVpcs) {
            if (vpcObj instanceof String vpcId && !vpcId.isBlank()) {
                String trimmedVpcId = vpcId.trim();
                if (!hasResolvedVpcEdge(context, igw.getId(),
                        CloudResourceRelationshipReconciler.REL_ATTACHED_TO_VPC, trimmedVpcId)) {
                    findings.add(buildFinding(context, igw, trimmedVpcId,
                            CloudResourceRelationshipReconciler.REL_ATTACHED_TO_VPC));
                    break;
                }
            }
        }
    }

    private boolean hasResolvedVpcEdge(
            FindingEvaluationContext context,
            java.util.UUID resourceId,
            String expectedRelType,
            String expectedVpcId) {

        List<CloudResourceRelationship> edges = context.outgoingEdges(resourceId, expectedRelType);
        for (CloudResourceRelationship edge : edges) {
            CloudResource target = context.getResourcesById().get(edge.getTargetResourceId());
            if (target == null || !"ACTIVE".equals(target.getLifecycleStatus())) {
                continue;
            }
            if (expectedVpcId.equals(target.getExternalResourceId())) {
                return true;
            }
        }
        return false;
    }

    private EvaluatedFinding buildFinding(
            FindingEvaluationContext context,
            CloudResource resource,
            String missingVpcId,
            String expectedRelType) {

        Map<String, Object> evidence = new LinkedHashMap<>();
        evidence.put("resourceType", resource.getResourceType());
        evidence.put("externalResourceId", resource.getExternalResourceId());
        evidence.put("missingVpcId", missingVpcId);
        evidence.put("expectedRelationshipType", expectedRelType);

        return new EvaluatedFinding(
                context.getOrganizationId(),
                context.getCloudConnectionId(),
                resource.getId(),
                RULE_ID,
                FINDING_TYPE,
                CloudFindingSeverity.LOW,
                "Missing VPC relationship for " + resource.getResourceType() + " " + resource.getExternalResourceId(),
                "Resource " + resource.getExternalResourceId() + " references VPC " + missingVpcId
                        + ", but no active " + expectedRelType + " relationship to that VPC was resolved in persisted inventory.",
                evidence
        );
    }
}
