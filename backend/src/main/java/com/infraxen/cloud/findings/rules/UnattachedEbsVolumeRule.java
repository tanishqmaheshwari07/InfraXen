package com.infraxen.cloud.findings.rules;

import com.infraxen.cloud.entity.CloudFindingSeverity;
import com.infraxen.cloud.entity.CloudResource;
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
public class UnattachedEbsVolumeRule implements FindingRule {

    public static final String RULE_ID = "EBS_POTENTIALLY_UNATTACHED";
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
        for (CloudResource resource : context.getActiveResources()) {
            if (!"EBS_VOLUME".equals(resource.getResourceType()) || resource.getId() == null) {
                continue;
            }
            if (!"available".equalsIgnoreCase(resource.getStatus())) {
                continue;
            }

            Map<String, Object> details = resource.getDetails();
            if (details == null || !(details.get("attachedInstanceIds") instanceof Collection<?> attachedIds)) {
                continue;
            }
            if (!attachedIds.isEmpty()) {
                continue;
            }

            if (context.hasIncomingEdge(resource.getId(), CloudResourceRelationshipReconciler.REL_ATTACHED_VOLUME)) {
                continue;
            }

            Map<String, Object> evidence = new LinkedHashMap<>();
            evidence.put("volumeId", resource.getExternalResourceId());
            evidence.put("status", resource.getStatus());
            evidence.put("volumeType", details.getOrDefault("volumeType", ""));
            evidence.put("sizeGiB", details.getOrDefault("sizeGiB", 0));
            evidence.put("availabilityZone", details.getOrDefault("availabilityZone", ""));
            evidence.put("encrypted", details.getOrDefault("encrypted", false));
            evidence.put("attachedInstanceCount", 0);
            evidence.put("attachedRelationshipCount", 0);

            String label = resource.getResourceName() != null && !resource.getResourceName().isBlank()
                    ? resource.getResourceName()
                    : resource.getExternalResourceId();

            findings.add(new EvaluatedFinding(
                    context.getOrganizationId(),
                    context.getCloudConnectionId(),
                    resource.getId(),
                    RULE_ID,
                    FINDING_TYPE,
                    CloudFindingSeverity.MEDIUM,
                    "Potentially unattached EBS volume: " + label,
                    "EBS volume " + resource.getExternalResourceId()
                            + " reports status 'available' with no attached EC2 instances in discovered inventory. "
                            + "Review whether this volume is retained intentionally (for example as a backup or pending re-attachment) before taking manual action.",
                    evidence
            ));
        }
        return findings;
    }
}
