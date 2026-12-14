package com.infraxen.cloud.findings.rules;

import com.infraxen.cloud.entity.CloudResource;
import com.infraxen.cloud.entity.CloudResourceRelationship;
import com.infraxen.cloud.findings.FindingEvaluationContext;
import com.infraxen.cloud.service.impl.CloudResourceRelationshipReconciler;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

@Component
public class NetworkPathAnalyzer {

    public static final String ASSOC_EXPLICIT = "EXPLICIT";
    public static final String ASSOC_VPC_MAIN = "VPC_MAIN";
    public static final String ASSOC_NONE = "NONE";

    public static final String CONTEXT_EXPOSED = "PUBLIC_EXPOSURE_PATH";
    public static final String CONTEXT_RESTRICTED_BY_SG = "IGW_PATH_RESTRICTED_BY_SG";
    public static final String CONTEXT_NO_IGW_DEFAULT_ROUTE = "NO_IGW_DEFAULT_ROUTE";
    public static final String CONTEXT_INCOMPLETE_TOPOLOGY = "INCOMPLETE_TOPOLOGY";

    public static final Set<Integer> SENSITIVE_PORTS = Set.of(22, 3389, 3306, 5432, 6379, 27017);

    public record EffectiveRouteTable(
            CloudResource routeTable,
            String associationType
    ) {
    }

    public record DefaultIgwRoute(
            String destinationCidr,
            CloudResource internetGateway
    ) {
    }

    public record UnrestrictedIngressRule(
            String securityGroupId,
            String securityGroupName,
            String ipProtocol,
            Integer fromPort,
            Integer toPort,
            List<String> unrestrictedCidrs,
            boolean allTraffic,
            boolean sensitivePortExposed
    ) {
        public Map<String, Object> toEvidenceMap() {
            Map<String, Object> map = new LinkedHashMap<>();
            map.put("securityGroupId", securityGroupId);
            map.put("securityGroupName", securityGroupName);
            map.put("ipProtocol", ipProtocol);
            if (fromPort != null) {
                map.put("fromPort", fromPort);
            }
            if (toPort != null) {
                map.put("toPort", toPort);
            }
            map.put("unrestrictedCidrs", unrestrictedCidrs);
            map.put("allTraffic", allTraffic);
            map.put("sensitivePortExposed", sensitivePortExposed);
            return map;
        }
    }

    public record InstanceNetworkAnalysis(
            CloudResource instance,
            String publicIp,
            CloudResource vpc,
            String vpcId,
            CloudResource subnet,
            EffectiveRouteTable effectiveRouteTable,
            List<DefaultIgwRoute> activeIgwDefaultRoutes,
            boolean hasUnverifiedIgwRouteReference,
            List<CloudResource> attachedSecurityGroups,
            List<UnrestrictedIngressRule> unrestrictedIngressRules,
            boolean contextComplete,
            String contextStatus,
            String explanation
    ) {
        public boolean hasConfirmedPublicExposurePath() {
            return subnet != null
                    && effectiveRouteTable != null
                    && !activeIgwDefaultRoutes.isEmpty()
                    && !unrestrictedIngressRules.isEmpty();
        }

        public boolean hasSensitiveOrAllTrafficExposure() {
            return unrestrictedIngressRules.stream()
                    .anyMatch(rule -> rule.allTraffic() || rule.sensitivePortExposed());
        }
    }

    public InstanceNetworkAnalysis analyzeRunningPublicInstance(
            FindingEvaluationContext context,
            CloudResource instance) {

        if (context == null || instance == null || instance.getId() == null) {
            return null;
        }
        if (!"EC2_INSTANCE".equals(instance.getResourceType())
                || !"ACTIVE".equals(instance.getLifecycleStatus())
                || !"running".equalsIgnoreCase(instance.getStatus())) {
            return null;
        }
        if (context.getCloudConnectionId() != null
                && !context.getCloudConnectionId().equals(instance.getCloudConnectionId())) {
            return null;
        }

        Map<String, Object> details = instance.getDetails();
        if (details == null || !(details.get("publicIp") instanceof String rawPublicIp) || rawPublicIp.isBlank()) {
            return null;
        }
        String publicIp = rawPublicIp.trim();

        CloudResource subnet = resolveActiveSubnet(context, instance);
        CloudResource vpc = resolveActiveVpc(context, instance, subnet);
        String vpcId = vpc != null
                ? vpc.getExternalResourceId()
                : extractNonBlankString(subnet != null ? subnet.getDetails() : null, "vpcId",
                        extractNonBlankString(details, "vpcId", null));

        if (subnet == null) {
            return new InstanceNetworkAnalysis(
                    instance, publicIp, vpc, vpcId, null, null,
                    List.of(), false, List.of(), List.of(),
                    false, CONTEXT_INCOMPLETE_TOPOLOGY,
                    "Instance has a public IP, but no active LOCATED_IN_SUBNET relationship to a discovered subnet was resolved."
            );
        }

        EffectiveRouteTable effectiveRouteTable = resolveEffectiveRouteTable(context, subnet, vpc, vpcId);
        if (effectiveRouteTable == null) {
            return new InstanceNetworkAnalysis(
                    instance, publicIp, vpc, vpcId, subnet, null,
                    List.of(), false, List.of(), List.of(),
                    false, CONTEXT_INCOMPLETE_TOPOLOGY,
                    "Instance subnet " + subnet.getExternalResourceId()
                            + " has no explicit route table association and no VPC main route table in discovered inventory."
            );
        }

        Map<String, Object> rtDetails = effectiveRouteTable.routeTable().getDetails();
        if (rtDetails == null || !(rtDetails.get("routes") instanceof Collection<?> rawRoutes)) {
            return new InstanceNetworkAnalysis(
                    instance, publicIp, vpc, vpcId, subnet, effectiveRouteTable,
                    List.of(), false, List.of(), List.of(),
                    false, CONTEXT_INCOMPLETE_TOPOLOGY,
                    "Effective route table " + effectiveRouteTable.routeTable().getExternalResourceId()
                            + " is missing route entry metadata."
            );
        }

        IgwRouteResolution igwResolution = resolveDefaultIgwRoutes(
                context, effectiveRouteTable.routeTable(), rawRoutes, vpc, vpcId);
        List<CloudResource> securityGroups = resolveAttachedSecurityGroups(context, instance);
        List<UnrestrictedIngressRule> unrestrictedRules = extractUnrestrictedIngressRules(securityGroups);

        if (!igwResolution.activeIgwRoutes().isEmpty()) {
            if (!unrestrictedRules.isEmpty()) {
                return new InstanceNetworkAnalysis(
                        instance, publicIp, vpc, vpcId, subnet, effectiveRouteTable,
                        igwResolution.activeIgwRoutes(), igwResolution.hasUnverifiedIgwReference(),
                        securityGroups, unrestrictedRules,
                        true, CONTEXT_EXPOSED,
                        "Confirmed public exposure path via subnet, effective route table, attached internet gateway, and unrestricted security group ingress."
                );
            }
            return new InstanceNetworkAnalysis(
                    instance, publicIp, vpc, vpcId, subnet, effectiveRouteTable,
                    igwResolution.activeIgwRoutes(), igwResolution.hasUnverifiedIgwReference(),
                    securityGroups, List.of(),
                    true, CONTEXT_RESTRICTED_BY_SG,
                    "Instance has an active internet gateway default route, but attached security groups do not permit unrestricted 0.0.0.0/0 or ::/0 ingress."
            );
        }

        if (igwResolution.hasUnverifiedIgwReference()) {
            return new InstanceNetworkAnalysis(
                    instance, publicIp, vpc, vpcId, subnet, effectiveRouteTable,
                    List.of(), true, securityGroups, unrestrictedRules,
                    false, CONTEXT_INCOMPLETE_TOPOLOGY,
                    "Effective route table references an internet gateway default route, but the target gateway is missing, inactive, or not attached to the VPC."
            );
        }

        return new InstanceNetworkAnalysis(
                instance, publicIp, vpc, vpcId, subnet, effectiveRouteTable,
                List.of(), false, securityGroups, unrestrictedRules,
                true, CONTEXT_NO_IGW_DEFAULT_ROUTE,
                "Effective route table " + effectiveRouteTable.routeTable().getExternalResourceId()
                        + " (" + effectiveRouteTable.associationType() + ") has no active 0.0.0.0/0 or ::/0 route to an attached internet gateway."
        );
    }

    private CloudResource resolveActiveSubnet(FindingEvaluationContext context, CloudResource instance) {
        String expectedSubnetId = extractNonBlankString(instance.getDetails(), "subnetId", null);
        CloudResource fallback = null;
        for (CloudResourceRelationship edge : context.outgoingEdges(
                instance.getId(), CloudResourceRelationshipReconciler.REL_LOCATED_IN_SUBNET)) {
            CloudResource target = context.getResourcesById().get(edge.getTargetResourceId());
            if (isSameConnectionActiveType(context, target, "SUBNET")) {
                if (expectedSubnetId != null && expectedSubnetId.equals(target.getExternalResourceId())) {
                    return target;
                }
                if (fallback == null) {
                    fallback = target;
                }
            }
        }
        return fallback;
    }

    private CloudResource resolveActiveVpc(
            FindingEvaluationContext context,
            CloudResource instance,
            CloudResource subnet) {

        if (subnet != null) {
            for (CloudResourceRelationship edge : context.outgoingEdges(
                    subnet.getId(), CloudResourceRelationshipReconciler.REL_BELONGS_TO_VPC)) {
                CloudResource target = context.getResourcesById().get(edge.getTargetResourceId());
                if (isSameConnectionActiveType(context, target, "VPC")) {
                    return target;
                }
            }
        }
        for (CloudResourceRelationship edge : context.outgoingEdges(
                instance.getId(), CloudResourceRelationshipReconciler.REL_RUNS_IN_VPC)) {
            CloudResource target = context.getResourcesById().get(edge.getTargetResourceId());
            if (isSameConnectionActiveType(context, target, "VPC")) {
                return target;
            }
        }
        return null;
    }

    private EffectiveRouteTable resolveEffectiveRouteTable(
            FindingEvaluationContext context,
            CloudResource subnet,
            CloudResource vpc,
            String vpcId) {

        for (CloudResourceRelationship edge : context.incomingEdges(
                subnet.getId(), CloudResourceRelationshipReconciler.REL_ASSOCIATED_WITH_SUBNET)) {
            CloudResource rt = context.getResourcesById().get(edge.getSourceResourceId());
            if (isSameConnectionActiveType(context, rt, "ROUTE_TABLE")
                    && isSubnetAssociationActive(rt, subnet.getExternalResourceId())) {
                return new EffectiveRouteTable(rt, ASSOC_EXPLICIT);
            }
        }

        for (CloudResource candidate : context.getActiveResources()) {
            if (!isSameConnectionActiveType(context, candidate, "ROUTE_TABLE")) {
                continue;
            }
            Map<String, Object> details = candidate.getDetails();
            if (details == null || !Boolean.TRUE.equals(details.get("main"))) {
                continue;
            }
            if (belongsToSameVpc(context, candidate, vpc, vpcId)) {
                return new EffectiveRouteTable(candidate, ASSOC_VPC_MAIN);
            }
        }
        return null;
    }

    private boolean isSubnetAssociationActive(CloudResource routeTable, String subnetExternalId) {
        Map<String, Object> details = routeTable.getDetails();
        if (details == null || !(details.get("associations") instanceof Collection<?> associations)) {
            return true;
        }
        boolean sawEntry = false;
        for (Object item : associations) {
            if (!(item instanceof Map<?, ?> assoc)) {
                continue;
            }
            Object assocSubnet = assoc.get("subnetId");
            if (assocSubnet instanceof String s && subnetExternalId.equals(s.trim())) {
                sawEntry = true;
                Object stateObj = assoc.get("state");
                if (!(stateObj instanceof String state) || state.isBlank() || "associated".equalsIgnoreCase(state.trim())) {
                    return true;
                }
            }
        }
        return !sawEntry;
    }

    private boolean belongsToSameVpc(
            FindingEvaluationContext context,
            CloudResource resource,
            CloudResource vpc,
            String vpcId) {

        if (vpc != null) {
            for (CloudResourceRelationship edge : context.outgoingEdges(
                    resource.getId(), CloudResourceRelationshipReconciler.REL_BELONGS_TO_VPC)) {
                if (vpc.getId().equals(edge.getTargetResourceId())) {
                    return true;
                }
            }
        }
        if (vpcId != null) {
            String candidateVpcId = extractNonBlankString(resource.getDetails(), "vpcId", null);
            return vpcId.equals(candidateVpcId);
        }
        return false;
    }

    private record IgwRouteResolution(
            List<DefaultIgwRoute> activeIgwRoutes,
            boolean hasUnverifiedIgwReference
    ) {
    }

    private IgwRouteResolution resolveDefaultIgwRoutes(
            FindingEvaluationContext context,
            CloudResource routeTable,
            Collection<?> rawRoutes,
            CloudResource vpc,
            String vpcId) {

        Map<String, CloudResource> routedIgwsByExternalId = new LinkedHashMap<>();
        for (CloudResourceRelationship edge : context.outgoingEdges(
                routeTable.getId(), CloudResourceRelationshipReconciler.REL_ROUTES_TO_GATEWAY)) {
            CloudResource target = context.getResourcesById().get(edge.getTargetResourceId());
            if (isSameConnectionActiveType(context, target, "INTERNET_GATEWAY")) {
                routedIgwsByExternalId.put(target.getExternalResourceId(), target);
            }
        }

        List<DefaultIgwRoute> verifiedRoutes = new ArrayList<>();
        boolean unverifiedReference = false;

        for (Object item : rawRoutes) {
            if (!(item instanceof Map<?, ?> routeMap)) {
                continue;
            }
            String state = mapString(routeMap.get("state"));
            if (!"active".equalsIgnoreCase(state)) {
                continue;
            }

            String destCidr = resolveDefaultDestinationCidr(routeMap);
            if (destCidr == null) {
                continue;
            }

            String gatewayId = mapString(routeMap.get("gatewayId"));
            if (gatewayId.isBlank() || "local".equalsIgnoreCase(gatewayId)) {
                continue;
            }

            CloudResource igw = routedIgwsByExternalId.get(gatewayId);
            if (igw != null && isIgwAttachedToVpc(context, igw, vpc, vpcId)) {
                verifiedRoutes.add(new DefaultIgwRoute(destCidr, igw));
            } else if (gatewayId.startsWith("igw-") || igw != null) {
                unverifiedReference = true;
            }
        }

        return new IgwRouteResolution(List.copyOf(verifiedRoutes), unverifiedReference);
    }

    private String resolveDefaultDestinationCidr(Map<?, ?> routeMap) {
        String ipv4 = mapString(routeMap.get("destinationCidrBlock"));
        if ("0.0.0.0/0".equals(ipv4)) {
            return "0.0.0.0/0";
        }
        String ipv6 = mapString(routeMap.get("destinationIpv6CidrBlock"));
        if ("::/0".equals(ipv6)) {
            return "::/0";
        }
        return null;
    }

    private boolean isIgwAttachedToVpc(
            FindingEvaluationContext context,
            CloudResource igw,
            CloudResource vpc,
            String vpcId) {

        if ("DETACHED".equalsIgnoreCase(igw.getStatus())) {
            return false;
        }
        if (vpc != null) {
            for (CloudResourceRelationship edge : context.outgoingEdges(
                    igw.getId(), CloudResourceRelationshipReconciler.REL_ATTACHED_TO_VPC)) {
                if (vpc.getId().equals(edge.getTargetResourceId())) {
                    return true;
                }
            }
        }
        if (vpcId != null && igw.getDetails() != null
                && igw.getDetails().get("attachedVpcIds") instanceof Collection<?> attachedVpcs) {
            for (Object attached : attachedVpcs) {
                if (attached instanceof String s && vpcId.equals(s.trim())) {
                    return true;
                }
            }
        }
        return false;
    }

    private List<CloudResource> resolveAttachedSecurityGroups(
            FindingEvaluationContext context,
            CloudResource instance) {

        List<CloudResource> sgs = new ArrayList<>();
        Set<UUID> seenIds = new LinkedHashSet<>();
        for (CloudResourceRelationship edge : context.outgoingEdges(
                instance.getId(), CloudResourceRelationshipReconciler.REL_USES_SECURITY_GROUP)) {
            CloudResource target = context.getResourcesById().get(edge.getTargetResourceId());
            if (isSameConnectionActiveType(context, target, "SECURITY_GROUP") && seenIds.add(target.getId())) {
                sgs.add(target);
            }
        }
        return List.copyOf(sgs);
    }

    public List<UnrestrictedIngressRule> extractUnrestrictedIngressRules(CloudResource sg) {
        if (sg == null) {
            return List.of();
        }
        Map<String, Object> details = sg.getDetails();
        if (details == null || !(details.get("inboundRules") instanceof Collection<?> inboundRules)) {
            return List.of();
        }
        List<UnrestrictedIngressRule> results = new ArrayList<>();
        for (Object ruleObj : inboundRules) {
            if (!(ruleObj instanceof Map<?, ?> ruleMap)) {
                continue;
            }
            List<String> unrestrictedCidrs = new ArrayList<>();
            if (containsCidr(ruleMap.get("cidrRanges"), "0.0.0.0/0")) {
                unrestrictedCidrs.add("0.0.0.0/0");
            }
            if (containsCidr(ruleMap.get("ipv6Ranges"), "::/0")) {
                unrestrictedCidrs.add("::/0");
            }
            if (unrestrictedCidrs.isEmpty()) {
                continue;
            }

            String ipProtocol = mapString(ruleMap.get("ipProtocol"));
            Integer fromPort = toInteger(ruleMap.get("fromPort"));
            Integer toPort = toInteger(ruleMap.get("toPort"));
            boolean allTraffic = "-1".equals(ipProtocol) || "all".equalsIgnoreCase(ipProtocol);
            boolean sensitivePortExposed = allTraffic || coversSensitivePort(ipProtocol, fromPort, toPort);

            String sgName = sg.getResourceName() != null && !sg.getResourceName().isBlank()
                    ? sg.getResourceName()
                    : sg.getExternalResourceId();

            results.add(new UnrestrictedIngressRule(
                    sg.getExternalResourceId(),
                    sgName,
                    ipProtocol,
                    fromPort,
                    toPort,
                    List.copyOf(unrestrictedCidrs),
                    allTraffic,
                    sensitivePortExposed
            ));
        }
        return List.copyOf(results);
    }

    private List<UnrestrictedIngressRule> extractUnrestrictedIngressRules(List<CloudResource> securityGroups) {
        List<UnrestrictedIngressRule> results = new ArrayList<>();
        for (CloudResource sg : securityGroups) {
            results.addAll(extractUnrestrictedIngressRules(sg));
        }
        return List.copyOf(results);
    }

    private boolean coversSensitivePort(String ipProtocol, Integer fromPort, Integer toPort) {
        String normalizedProtocol = normalizeProtocol(ipProtocol);
        if (fromPort == null && toPort == null) {
            return "tcp".equals(normalizedProtocol)
                    || "udp".equals(normalizedProtocol)
                    || "-1".equals(normalizedProtocol);
        }
        int start = fromPort != null ? fromPort : toPort;
        int end = toPort != null ? toPort : fromPort;
        if (start > end) {
            int tmp = start;
            start = end;
            end = tmp;
        }
        for (int port : SENSITIVE_PORTS) {
            if (port >= start && port <= end) {
                return true;
            }
        }
        return false;
    }

    private String normalizeProtocol(String ipProtocol) {
        if (ipProtocol == null) {
            return "";
        }
        String trimmed = ipProtocol.trim().toLowerCase();
        return switch (trimmed) {
            case "6" -> "tcp";
            case "17" -> "udp";
            default -> trimmed;
        };
    }

    private boolean containsCidr(Object cidrsObj, String targetCidr) {
        if (!(cidrsObj instanceof Collection<?> cidrs)) {
            return false;
        }
        for (Object item : cidrs) {
            if (item instanceof String s && targetCidr.equals(s.trim())) {
                return true;
            }
        }
        return false;
    }

    private boolean isSameConnectionActiveType(
            FindingEvaluationContext context,
            CloudResource resource,
            String expectedType) {

        if (resource == null || resource.getId() == null) {
            return false;
        }
        if (!"ACTIVE".equals(resource.getLifecycleStatus()) || !expectedType.equals(resource.getResourceType())) {
            return false;
        }
        return context.getCloudConnectionId() == null
                || context.getCloudConnectionId().equals(resource.getCloudConnectionId());
    }

    private String extractNonBlankString(Map<String, Object> details, String key, String fallback) {
        if (details != null && details.get(key) instanceof String s && !s.isBlank()) {
            return s.trim();
        }
        return fallback;
    }

    private String mapString(Object value) {
        return value instanceof String s ? s.trim() : "";
    }

    private Integer toInteger(Object value) {
        if (value instanceof Number n) {
            return n.intValue();
        }
        if (value instanceof String s && !s.isBlank()) {
            try {
                return Integer.parseInt(s.trim());
            } catch (NumberFormatException ignored) {
                return null;
            }
        }
        return null;
    }
}
