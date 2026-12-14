package com.infraxen.cloud.findings.rules;

import com.infraxen.cloud.entity.CloudFindingSeverity;
import com.infraxen.cloud.entity.CloudResource;
import com.infraxen.cloud.entity.CloudResourceRelationship;
import com.infraxen.cloud.findings.EvaluatedFinding;
import com.infraxen.cloud.findings.FindingEvaluationContext;
import com.infraxen.cloud.findings.FindingRule;
import com.infraxen.cloud.findings.rules.NetworkPathAnalyzer.InstanceNetworkAnalysis;
import com.infraxen.cloud.findings.rules.NetworkPathAnalyzer.UnrestrictedIngressRule;
import com.infraxen.cloud.service.impl.CloudResourceRelationshipReconciler;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

@Component
public class SecurityGroupUnrestrictedIngressRule implements FindingRule {

    public static final String RULE_ID = "SECURITY_GROUP_UNRESTRICTED_INGRESS_IN_USE";
    public static final String FINDING_TYPE = "NETWORK_EXPOSURE";

    private static final Set<String> SUPPORTED_WORKLOAD_TYPES = Set.of("EC2_INSTANCE", "NETWORK_INTERFACE");

    private final NetworkPathAnalyzer networkPathAnalyzer;

    @Autowired
    public SecurityGroupUnrestrictedIngressRule(NetworkPathAnalyzer networkPathAnalyzer) {
        this.networkPathAnalyzer = networkPathAnalyzer;
    }

    public SecurityGroupUnrestrictedIngressRule() {
        this(new NetworkPathAnalyzer());
    }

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
        for (CloudResource sg : context.getActiveResources()) {
            if (sg.getId() == null || !"SECURITY_GROUP".equals(sg.getResourceType())) {
                continue;
            }
            if (context.getCloudConnectionId() != null
                    && !context.getCloudConnectionId().equals(sg.getCloudConnectionId())) {
                continue;
            }

            List<UnrestrictedIngressRule> unrestrictedRules = networkPathAnalyzer.extractUnrestrictedIngressRules(sg);
            if (unrestrictedRules.isEmpty()) {
                continue;
            }

            List<CloudResource> attachedWorkloads = resolveAttachedActiveWorkloads(context, sg.getId());
            if (attachedWorkloads.isEmpty()) {
                continue;
            }

            List<CloudResource> uncoveredWorkloads = new ArrayList<>();
            List<CloudResource> p1CoveredWorkloads = new ArrayList<>();
            List<Map<String, Object>> attachedWorkloadEvidence = new ArrayList<>();

            for (CloudResource workload : attachedWorkloads) {
                boolean coveredByP1 = isCoveredByP1(context, workload);
                if (coveredByP1) {
                    p1CoveredWorkloads.add(workload);
                } else {
                    uncoveredWorkloads.add(workload);
                }
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("resourceId", workload.getId().toString());
                item.put("externalResourceId", workload.getExternalResourceId());
                item.put("resourceType", workload.getResourceType());
                item.put("coveredByP1", coveredByP1);
                attachedWorkloadEvidence.add(item);
            }

            // Avoid duplicating P1 risk when every attached workload is already flagged by EC2_PUBLIC_EXPOSURE_PATH.
            if (uncoveredWorkloads.isEmpty()) {
                continue;
            }

            boolean sensitiveOrAllTraffic = unrestrictedRules.stream()
                    .anyMatch(rule -> rule.allTraffic() || rule.sensitivePortExposed());
            CloudFindingSeverity severity = sensitiveOrAllTraffic
                    ? CloudFindingSeverity.HIGH
                    : CloudFindingSeverity.MEDIUM;

            String sgName = sg.getResourceName() != null && !sg.getResourceName().isBlank()
                    ? sg.getResourceName()
                    : sg.getExternalResourceId();
            String vpcId = sg.getDetails() != null && sg.getDetails().get("vpcId") instanceof String v && !v.isBlank()
                    ? v.trim()
                    : "";

            String overlapClassification = p1CoveredWorkloads.isEmpty()
                    ? "NONE"
                    : "PARTIAL_OVERLAP_UNCOVERED_WORKLOADS";

            Set<String> unrestrictedCidrs = new LinkedHashSet<>();
            List<Map<String, Object>> ruleEvidence = new ArrayList<>();
            for (UnrestrictedIngressRule rule : unrestrictedRules) {
                unrestrictedCidrs.addAll(rule.unrestrictedCidrs());
                ruleEvidence.add(rule.toEvidenceMap());
            }

            Map<String, Object> evidence = new LinkedHashMap<>();
            evidence.put("securityGroupId", sg.getExternalResourceId());
            evidence.put("securityGroupName", sgName);
            if (!vpcId.isBlank()) {
                evidence.put("vpcId", vpcId);
            }
            evidence.put("unrestrictedCidrs", List.copyOf(unrestrictedCidrs));
            evidence.put("unrestrictedRules", ruleEvidence);
            evidence.put("sensitiveOrAllTraffic", sensitiveOrAllTraffic);
            evidence.put("attachedWorkloads", attachedWorkloadEvidence);
            evidence.put("uncoveredWorkloadIds", uncoveredWorkloads.stream()
                    .map(CloudResource::getExternalResourceId)
                    .toList());
            evidence.put("p1CoveredWorkloadIds", p1CoveredWorkloads.stream()
                    .map(CloudResource::getExternalResourceId)
                    .toList());
            evidence.put("p1OverlapClassification", overlapClassification);
            evidence.put("visibilityBoundary",
                    "Evaluates security group ingress rules and route-table exposure context; NACLs and host firewalls are not evaluated.");

            String title = sensitiveOrAllTraffic
                    ? "Security group in use allows unrestricted sensitive/all-traffic ingress: " + sgName
                    : "Security group in use allows unrestricted ingress: " + sgName;

            String description = String.format(
                    "Active security group %s (%s) permits unrestricted %s ingress and is attached to %d active workload(s) "
                            + "not covered by confirmed EC2_PUBLIC_EXPOSURE_PATH (%s). This is a security group configuration risk "
                            + "that widens lateral or future public exposure even without an active IGW path. "
                            + "Evaluation reflects VPC route tables and security groups (NACLs and host firewalls are not evaluated).",
                    sg.getExternalResourceId(),
                    sgName,
                    String.join(", ", unrestrictedCidrs),
                    uncoveredWorkloads.size(),
                    uncoveredWorkloads.stream().map(CloudResource::getExternalResourceId).collect(java.util.stream.Collectors.joining(", "))
            );

            findings.add(new EvaluatedFinding(
                    context.getOrganizationId(),
                    context.getCloudConnectionId(),
                    sg.getId(),
                    RULE_ID,
                    FINDING_TYPE,
                    severity,
                    title,
                    description,
                    evidence
            ));
        }
        return findings;
    }

    private List<CloudResource> resolveAttachedActiveWorkloads(FindingEvaluationContext context, UUID securityGroupId) {
        List<CloudResource> workloads = new ArrayList<>();
        Set<UUID> seenIds = new LinkedHashSet<>();
        for (CloudResourceRelationship edge : context.incomingEdges(
                securityGroupId, CloudResourceRelationshipReconciler.REL_USES_SECURITY_GROUP)) {
            CloudResource source = context.getResourcesById().get(edge.getSourceResourceId());
            if (source == null || source.getId() == null) {
                continue;
            }
            if (!"ACTIVE".equals(source.getLifecycleStatus())
                    || !SUPPORTED_WORKLOAD_TYPES.contains(source.getResourceType())) {
                continue;
            }
            if (context.getCloudConnectionId() != null
                    && !context.getCloudConnectionId().equals(source.getCloudConnectionId())) {
                continue;
            }
            if (seenIds.add(source.getId())) {
                workloads.add(source);
            }
        }
        return workloads;
    }

    private boolean isCoveredByP1(FindingEvaluationContext context, CloudResource workload) {
        if ("EC2_INSTANCE".equals(workload.getResourceType())) {
            InstanceNetworkAnalysis analysis = networkPathAnalyzer.analyzeRunningPublicInstance(context, workload);
            return analysis != null && analysis.hasConfirmedPublicExposurePath();
        }
        if ("NETWORK_INTERFACE".equals(workload.getResourceType())) {
            List<CloudResource> attachedInstances = new ArrayList<>();
            for (CloudResourceRelationship edge : context.outgoingEdges(
                    workload.getId(), CloudResourceRelationshipReconciler.REL_ATTACHED_TO_INSTANCE)) {
                CloudResource target = context.getResourcesById().get(edge.getTargetResourceId());
                if (target != null
                        && "ACTIVE".equals(target.getLifecycleStatus())
                        && "EC2_INSTANCE".equals(target.getResourceType())
                        && (context.getCloudConnectionId() == null
                                || context.getCloudConnectionId().equals(target.getCloudConnectionId()))) {
                    attachedInstances.add(target);
                }
            }
            if (attachedInstances.isEmpty()) {
                return false;
            }
            for (CloudResource instance : attachedInstances) {
                InstanceNetworkAnalysis analysis = networkPathAnalyzer.analyzeRunningPublicInstance(context, instance);
                if (analysis == null || !analysis.hasConfirmedPublicExposurePath()) {
                    return false;
                }
            }
            return true;
        }
        return false;
    }
}
