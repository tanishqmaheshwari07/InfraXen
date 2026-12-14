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
public class UnusedNatGatewayRule implements FindingRule {

    public static final String RULE_ID = "NAT_GATEWAY_POTENTIALLY_UNUSED";
    public static final String FINDING_TYPE = "COST_OBSERVATION";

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
        for (CloudResource nat : context.getActiveResources()) {
            if (nat.getId() == null || !"NAT_GATEWAY".equals(nat.getResourceType())) {
                continue;
            }
            if (context.getCloudConnectionId() != null
                    && !context.getCloudConnectionId().equals(nat.getCloudConnectionId())) {
                continue;
            }

            Map<String, Object> details = nat.getDetails();
            String natState = extractNatState(nat, details);
            if (!"available".equalsIgnoreCase(natState)) {
                continue;
            }

            String vpcId = extractNonBlankString(details, "vpcId");
            if (vpcId == null) {
                continue;
            }

            CloudResource activeVpc = resolveActiveVpc(context, nat, vpcId);
            if (activeVpc == null) {
                continue;
            }

            List<CloudResource> vpcRouteTables = resolveCompleteVpcRouteTables(context, activeVpc, vpcId);
            if (vpcRouteTables == null || vpcRouteTables.isEmpty()) {
                // Incomplete or missing route-table inventory for this VPC; avoid false positives.
                continue;
            }

            if (isNatReferencedByActiveRouteTable(context, nat, vpcRouteTables)) {
                continue;
            }

            String subnetId = extractNonBlankString(details, "subnetId");
            String connectivityType = extractNonBlankString(details, "connectivityType");
            List<String> checkedRouteTableIds = vpcRouteTables.stream()
                    .map(CloudResource::getExternalResourceId)
                    .toList();

            Map<String, Object> evidence = new LinkedHashMap<>();
            evidence.put("natGatewayId", nat.getExternalResourceId());
            evidence.put("vpcId", vpcId);
            if (subnetId != null) {
                evidence.put("subnetId", subnetId);
            }
            evidence.put("natState", natState);
            if (connectivityType != null) {
                evidence.put("connectivityType", connectivityType);
            }
            evidence.put("checkedRouteTableIds", checkedRouteTableIds);
            evidence.put("routeUsageResult", "NO_ACTIVE_ROUTE_REFERENCE");
            evidence.put("visibilityLimitations",
                    "Evaluates route tables in the discovered VPC and cloud connection; packet/byte traffic metrics and cross-account routing are not evaluated.");

            String label = nat.getResourceName() != null && !nat.getResourceName().isBlank()
                    ? nat.getResourceName()
                    : nat.getExternalResourceId();

            findings.add(new EvaluatedFinding(
                    context.getOrganizationId(),
                    context.getCloudConnectionId(),
                    nat.getId(),
                    RULE_ID,
                    FINDING_TYPE,
                    CloudFindingSeverity.MEDIUM,
                    "Potentially unused NAT gateway: " + label,
                    "Active NAT gateway " + nat.getExternalResourceId() + " in VPC " + vpcId
                            + " is not referenced by any active route table (" + String.join(", ", checkedRouteTableIds)
                            + ") in discovered inventory. This may represent a cost optimization opportunity; "
                            + "review CloudWatch traffic metrics and routing plans before taking manual action.",
                    evidence
            ));
        }
        return findings;
    }

    private String extractNatState(CloudResource nat, Map<String, Object> details) {
        String detailState = extractNonBlankString(details, "state");
        if (detailState != null) {
            return detailState;
        }
        return nat.getStatus() == null ? "" : nat.getStatus().trim();
    }

    private CloudResource resolveActiveVpc(FindingEvaluationContext context, CloudResource nat, String expectedVpcId) {
        for (CloudResourceRelationship edge : context.outgoingEdges(
                nat.getId(), CloudResourceRelationshipReconciler.REL_BELONGS_TO_VPC)) {
            CloudResource target = context.getResourcesById().get(edge.getTargetResourceId());
            if (target != null
                    && "ACTIVE".equals(target.getLifecycleStatus())
                    && "VPC".equals(target.getResourceType())
                    && expectedVpcId.equals(target.getExternalResourceId())
                    && (context.getCloudConnectionId() == null
                            || context.getCloudConnectionId().equals(target.getCloudConnectionId()))) {
                return target;
            }
        }
        return null;
    }

    private List<CloudResource> resolveCompleteVpcRouteTables(
            FindingEvaluationContext context,
            CloudResource activeVpc,
            String vpcId) {

        List<CloudResource> matching = new ArrayList<>();
        for (CloudResource candidate : context.getActiveResources()) {
            if (candidate.getId() == null || !"ROUTE_TABLE".equals(candidate.getResourceType())) {
                continue;
            }
            if (context.getCloudConnectionId() != null
                    && !context.getCloudConnectionId().equals(candidate.getCloudConnectionId())) {
                continue;
            }
            if (!belongsToVpc(context, candidate, activeVpc, vpcId)) {
                continue;
            }
            Map<String, Object> rtDetails = candidate.getDetails();
            if (rtDetails == null || !(rtDetails.get("routes") instanceof Collection<?>)) {
                // Route table inventory is incomplete; bail out so we do not emit a misleading finding.
                return null;
            }
            matching.add(candidate);
        }
        return matching;
    }

    private boolean belongsToVpc(
            FindingEvaluationContext context,
            CloudResource routeTable,
            CloudResource activeVpc,
            String vpcId) {

        for (CloudResourceRelationship edge : context.outgoingEdges(
                routeTable.getId(), CloudResourceRelationshipReconciler.REL_BELONGS_TO_VPC)) {
            if (activeVpc.getId().equals(edge.getTargetResourceId())) {
                return true;
            }
        }
        String rtVpcId = extractNonBlankString(routeTable.getDetails(), "vpcId");
        return vpcId.equals(rtVpcId);
    }

    private boolean isNatReferencedByActiveRouteTable(
            FindingEvaluationContext context,
            CloudResource nat,
            List<CloudResource> vpcRouteTables) {

        String natExternalId = nat.getExternalResourceId();
        for (CloudResourceRelationship edge : context.incomingEdges(
                nat.getId(), CloudResourceRelationshipReconciler.REL_ROUTES_TO_NAT_GATEWAY)) {
            CloudResource source = context.getResourcesById().get(edge.getSourceResourceId());
            if (source != null
                    && "ACTIVE".equals(source.getLifecycleStatus())
                    && "ROUTE_TABLE".equals(source.getResourceType())
                    && (context.getCloudConnectionId() == null
                            || context.getCloudConnectionId().equals(source.getCloudConnectionId()))) {
                if (!isOnlyBlackholeNatRoute(source, natExternalId)) {
                    return true;
                }
            }
        }

        for (CloudResource rt : vpcRouteTables) {
            if (hasNonBlackholeNatRoute(rt, natExternalId)) {
                return true;
            }
        }
        return false;
    }

    private boolean isOnlyBlackholeNatRoute(CloudResource routeTable, String natExternalId) {
        Map<String, Object> details = routeTable.getDetails();
        if (details == null || !(details.get("routes") instanceof Collection<?> routes)) {
            return false;
        }
        boolean sawBlackhole = false;
        for (Object routeObj : routes) {
            if (!(routeObj instanceof Map<?, ?> routeMap)) {
                continue;
            }
            Object targetNat = routeMap.get("natGatewayId");
            if (targetNat instanceof String s && natExternalId.equals(s.trim())) {
                Object stateObj = routeMap.get("state");
                if (stateObj instanceof String state && "blackhole".equalsIgnoreCase(state.trim())) {
                    sawBlackhole = true;
                } else {
                    return false;
                }
            }
        }
        return sawBlackhole;
    }

    private boolean hasNonBlackholeNatRoute(CloudResource routeTable, String natExternalId) {
        Map<String, Object> details = routeTable.getDetails();
        if (details == null || !(details.get("routes") instanceof Collection<?> routes)) {
            return true;
        }
        for (Object routeObj : routes) {
            if (!(routeObj instanceof Map<?, ?> routeMap)) {
                continue;
            }
            Object targetNat = routeMap.get("natGatewayId");
            if (targetNat instanceof String s && natExternalId.equals(s.trim())) {
                Object stateObj = routeMap.get("state");
                if (!(stateObj instanceof String state) || !"blackhole".equalsIgnoreCase(state.trim())) {
                    return true;
                }
            }
        }
        return false;
    }

    private String extractNonBlankString(Map<String, Object> details, String key) {
        if (details != null && details.get(key) instanceof String s && !s.isBlank()) {
            return s.trim();
        }
        return null;
    }
}
