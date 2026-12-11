package com.infraxen.cloud.findings.rules;

import com.infraxen.cloud.entity.CloudConnection;
import com.infraxen.cloud.entity.CloudFindingSeverity;
import com.infraxen.cloud.entity.CloudResource;
import com.infraxen.cloud.findings.EvaluatedFinding;
import com.infraxen.cloud.findings.FindingEvaluationContext;
import com.infraxen.cloud.findings.FindingRule;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Component
public class StaleInventoryRule implements FindingRule {

    public static final String RULE_ID = "INVENTORY_POTENTIALLY_STALE";
    public static final String RESOURCE_RULE_ID = "RESOURCE_POTENTIALLY_STALE";
    public static final String FINDING_TYPE = "STALE_INVENTORY";
    public static final Duration DEFAULT_STALE_THRESHOLD = Duration.ofHours(24);

    @Override
    public String ruleId() {
        return RULE_ID;
    }

    @Override
    public List<EvaluatedFinding> evaluate(FindingEvaluationContext context) {
        if (context.isSyncRunning()) {
            return List.of();
        }

        List<EvaluatedFinding> findings = new ArrayList<>();
        CloudConnection connection = context.getConnection();
        OffsetDateTime lastSuccess = connection.getLastSuccessfulSyncAt();

        if (lastSuccess != null) {
            Duration age = Duration.between(lastSuccess, context.getEvaluatedAt());
            if (age.compareTo(DEFAULT_STALE_THRESHOLD) > 0) {
                Map<String, Object> evidence = new LinkedHashMap<>();
                evidence.put("syncStatus", connection.getSyncStatus());
                evidence.put("lastSuccessfulSyncAt", lastSuccess.toString());
                if (connection.getLastSyncAttemptAt() != null) {
                    evidence.put("lastSyncAttemptAt", connection.getLastSyncAttemptAt().toString());
                }
                evidence.put("staleThresholdHours", DEFAULT_STALE_THRESHOLD.toHours());
                evidence.put("hoursSinceLastSuccess", age.toHours());

                findings.add(new EvaluatedFinding(
                        context.getOrganizationId(),
                        context.getCloudConnectionId(),
                        null,
                        RULE_ID,
                        FINDING_TYPE,
                        CloudFindingSeverity.INFO,
                        "Cloud inventory may be stale for " + connection.getConnectionName(),
                        "No successful discovery sync has completed within the last "
                                + DEFAULT_STALE_THRESHOLD.toHours()
                                + " hours. This indicates outdated inventory telemetry rather than a confirmed cloud misconfiguration.",
                        evidence
                ));
            }
        }

        for (CloudResource resource : context.getAllResources()) {
            if (resource.getId() == null || !"STALE".equals(resource.getLifecycleStatus())) {
                continue;
            }

            Map<String, Object> evidence = new LinkedHashMap<>();
            evidence.put("resourceType", resource.getResourceType());
            evidence.put("externalResourceId", resource.getExternalResourceId());
            evidence.put("lifecycleStatus", resource.getLifecycleStatus());
            if (resource.getLastSeenAt() != null) {
                evidence.put("lastSeenAt", resource.getLastSeenAt().toString());
            }
            if (lastSuccess != null) {
                evidence.put("lastSuccessfulSyncAt", lastSuccess.toString());
            }

            findings.add(new EvaluatedFinding(
                    context.getOrganizationId(),
                    context.getCloudConnectionId(),
                    resource.getId(),
                    RESOURCE_RULE_ID,
                    FINDING_TYPE,
                    CloudFindingSeverity.INFO,
                    "Potentially stale inventory record: " + resource.getExternalResourceId(),
                    "Resource " + resource.getExternalResourceId()
                            + " was not observed in the latest completed discovery sync and is marked STALE. "
                            + "Verify sync completeness before treating this as a deleted or misconfigured resource.",
                    evidence
            ));
        }

        return findings;
    }
}
