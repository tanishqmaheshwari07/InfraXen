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
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

@Component
public class UnencryptedAttachedEbsRule implements FindingRule {

    public static final String RULE_ID = "EC2_UNENCRYPTED_ATTACHED_EBS";
    public static final String FINDING_TYPE = "DATA_PROTECTION";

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
        for (CloudResource ec2 : context.getActiveResources()) {
            if (ec2.getId() == null || !"EC2_INSTANCE".equals(ec2.getResourceType())) {
                continue;
            }
            if (context.getCloudConnectionId() != null
                    && !context.getCloudConnectionId().equals(ec2.getCloudConnectionId())) {
                continue;
            }

            List<CloudResource> unencryptedVolumes = new ArrayList<>();
            Set<UUID> seenVolumeIds = new LinkedHashSet<>();

            for (CloudResourceRelationship edge : context.outgoingEdges(
                    ec2.getId(), CloudResourceRelationshipReconciler.REL_ATTACHED_VOLUME)) {
                CloudResource volume = context.getResourcesById().get(edge.getTargetResourceId());
                if (volume == null || volume.getId() == null) {
                    continue;
                }
                if (!"ACTIVE".equals(volume.getLifecycleStatus())
                        || !"EBS_VOLUME".equals(volume.getResourceType())) {
                    continue;
                }
                if (context.getCloudConnectionId() != null
                        && !context.getCloudConnectionId().equals(volume.getCloudConnectionId())) {
                    continue;
                }
                if (isExplicitlyUnencrypted(volume) && seenVolumeIds.add(volume.getId())) {
                    unencryptedVolumes.add(volume);
                }
            }

            if (unencryptedVolumes.isEmpty()) {
                continue;
            }

            List<String> volumeIds = new ArrayList<>();
            List<Map<String, Object>> volumeEvidence = new ArrayList<>();
            long totalGiB = 0;

            for (CloudResource volume : unencryptedVolumes) {
                Map<String, Object> volDetails = volume.getDetails();
                volumeIds.add(volume.getExternalResourceId());

                Map<String, Object> item = new LinkedHashMap<>();
                item.put("volumeId", volume.getExternalResourceId());
                item.put("encrypted", false);
                if (volDetails.get("volumeType") instanceof String vt && !vt.isBlank()) {
                    item.put("volumeType", vt.trim());
                }
                if (volDetails.get("sizeGiB") instanceof Number n) {
                    item.put("sizeGiB", n.longValue());
                    totalGiB += n.longValue();
                }
                if (volume.getStatus() != null && !volume.getStatus().isBlank()) {
                    item.put("status", volume.getStatus());
                }
                volumeEvidence.add(item);
            }

            Map<String, Object> evidence = new LinkedHashMap<>();
            evidence.put("instanceId", ec2.getExternalResourceId());
            if (ec2.getStatus() != null && !ec2.getStatus().isBlank()) {
                evidence.put("instanceStatus", ec2.getStatus());
            }
            evidence.put("unencryptedVolumeCount", unencryptedVolumes.size());
            evidence.put("attachedVolumeIds", volumeIds);
            evidence.put("totalUnencryptedGiB", totalGiB);
            evidence.put("volumes", volumeEvidence);

            String label = ec2.getResourceName() != null && !ec2.getResourceName().isBlank()
                    ? ec2.getResourceName()
                    : ec2.getExternalResourceId();

            findings.add(new EvaluatedFinding(
                    context.getOrganizationId(),
                    context.getCloudConnectionId(),
                    ec2.getId(),
                    RULE_ID,
                    FINDING_TYPE,
                    CloudFindingSeverity.MEDIUM,
                    "EC2 instance has unencrypted attached EBS storage: " + label,
                    String.format(
                            "Active EC2 instance %s is attached to %d unencrypted EBS volume(s) (%s, %d GiB total) "
                                    + "with explicit encrypted=false metadata. Review data-at-rest encryption requirements "
                                    + "for these volumes before performing manual migration.",
                            ec2.getExternalResourceId(),
                            unencryptedVolumes.size(),
                            String.join(", ", volumeIds),
                            totalGiB
                    ),
                    evidence
            ));
        }
        return findings;
    }

    private boolean isExplicitlyUnencrypted(CloudResource volume) {
        Map<String, Object> details = volume.getDetails();
        return details != null && Boolean.FALSE.equals(details.get("encrypted"));
    }
}
