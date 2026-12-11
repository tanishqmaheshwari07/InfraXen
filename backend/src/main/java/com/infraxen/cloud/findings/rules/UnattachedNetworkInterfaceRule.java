package com.infraxen.cloud.findings.rules;

import com.infraxen.cloud.entity.CloudFindingSeverity;
import com.infraxen.cloud.entity.CloudResource;
import com.infraxen.cloud.findings.EvaluatedFinding;
import com.infraxen.cloud.findings.FindingEvaluationContext;
import com.infraxen.cloud.findings.FindingRule;
import com.infraxen.cloud.service.impl.CloudResourceRelationshipReconciler;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Component
public class UnattachedNetworkInterfaceRule implements FindingRule {

    public static final String RULE_ID = "ENI_POTENTIALLY_UNUSED";
    public static final String FINDING_TYPE = "UNUSED_NETWORK_RESOURCE";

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
            if (!"NETWORK_INTERFACE".equals(resource.getResourceType()) || resource.getId() == null) {
                continue;
            }

            Map<String, Object> details = resource.getDetails();
            if (details == null) {
                continue;
            }

            String eniStatus = details.get("status") instanceof String s && !s.isBlank()
                    ? s
                    : resource.getStatus();
            if (!"available".equalsIgnoreCase(eniStatus)) {
                continue;
            }

            Object attachedInstanceObj = details.get("attachedInstanceId");
            if (attachedInstanceObj instanceof String attachedId && !attachedId.isBlank()) {
                continue;
            }

            String interfaceType = details.get("interfaceType") instanceof String type ? type : "";
            if (!interfaceType.isBlank() && !"interface".equalsIgnoreCase(interfaceType)) {
                continue;
            }

            if (context.hasOutgoingEdge(resource.getId(), CloudResourceRelationshipReconciler.REL_ATTACHED_TO_INSTANCE)) {
                continue;
            }

            Map<String, Object> evidence = new LinkedHashMap<>();
            evidence.put("networkInterfaceId", resource.getExternalResourceId());
            evidence.put("status", eniStatus);
            evidence.put("interfaceType", interfaceType.isBlank() ? "interface" : interfaceType);
            evidence.put("vpcId", details.getOrDefault("vpcId", ""));
            evidence.put("subnetId", details.getOrDefault("subnetId", ""));
            evidence.put("privateIpAddress", details.getOrDefault("privateIpAddress", ""));

            findings.add(new EvaluatedFinding(
                    context.getOrganizationId(),
                    context.getCloudConnectionId(),
                    resource.getId(),
                    RULE_ID,
                    FINDING_TYPE,
                    CloudFindingSeverity.LOW,
                    "Potentially unused network interface: " + resource.getExternalResourceId(),
                    "Elastic Network Interface " + resource.getExternalResourceId()
                            + " reports AWS status 'available' with no attached instance. "
                            + "Confirm it is not reserved for upcoming workloads before manual cleanup.",
                    evidence
            ));
        }
        return findings;
    }
}
