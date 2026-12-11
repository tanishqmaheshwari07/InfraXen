package com.infraxen.cloud.findings;

import com.infraxen.cloud.entity.CloudFinding;
import com.infraxen.cloud.entity.CloudFindingStatus;
import com.infraxen.cloud.repository.CloudFindingRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Component
@RequiredArgsConstructor
public class CloudFindingsReconciler {

    private static final List<CloudFindingStatus> ACTIVE_STATUSES =
            List.of(CloudFindingStatus.OPEN, CloudFindingStatus.ACKNOWLEDGED);

    private final CloudFindingRepository cloudFindingRepository;

    private record FindingKey(UUID resourceId, String ruleId) {
    }

    public List<CloudFinding> reconcile(
            UUID organizationId,
            UUID connectionId,
            List<EvaluatedFinding> evaluatedFindings,
            OffsetDateTime evaluatedAt) {

        if (organizationId == null || connectionId == null) {
            return List.of();
        }

        OffsetDateTime timestamp = evaluatedAt == null ? OffsetDateTime.now() : evaluatedAt;

        Map<FindingKey, EvaluatedFinding> desiredByKey = new LinkedHashMap<>();
        if (evaluatedFindings != null) {
            for (EvaluatedFinding finding : evaluatedFindings) {
                if (finding == null
                        || !organizationId.equals(finding.organizationId())
                        || !connectionId.equals(finding.cloudConnectionId())
                        || finding.ruleId() == null
                        || finding.ruleId().isBlank()) {
                    continue;
                }
                desiredByKey.putIfAbsent(
                        new FindingKey(finding.resourceId(), finding.ruleId()),
                        finding
                );
            }
        }

        List<CloudFinding> existingActive =
                cloudFindingRepository.findAllByOrganizationIdAndCloudConnectionIdAndStatusIn(
                        organizationId,
                        connectionId,
                        ACTIVE_STATUSES
                );

        List<CloudFinding> toSave = new ArrayList<>();
        Map<FindingKey, CloudFinding> matchedActive = new LinkedHashMap<>();

        for (CloudFinding existing : existingActive) {
            FindingKey key = new FindingKey(existing.getResourceId(), existing.getRuleId());
            EvaluatedFinding recurring = desiredByKey.get(key);

            if (recurring != null) {
                // Preserve firstDetectedAt and ACKNOWLEDGED/OPEN status for recurring findings
                existing.setFindingType(recurring.findingType());
                existing.setSeverity(recurring.severity());
                existing.setTitle(recurring.title());
                existing.setDescription(recurring.description());
                existing.setEvidence(recurring.evidence() == null ? Map.of() : recurring.evidence());
                existing.setLastDetectedAt(timestamp);
                existing.setLastEvaluatedAt(timestamp);
                existing.setResolvedAt(null);
                toSave.add(existing);
                matchedActive.put(key, existing);
            } else {
                existing.setStatus(CloudFindingStatus.RESOLVED);
                existing.setLastEvaluatedAt(timestamp);
                existing.setResolvedAt(timestamp);
                toSave.add(existing);
            }
        }

        for (Map.Entry<FindingKey, EvaluatedFinding> entry : desiredByKey.entrySet()) {
            if (matchedActive.containsKey(entry.getKey())) {
                continue;
            }
            EvaluatedFinding evaluated = entry.getValue();
            CloudFinding created = new CloudFinding();
            created.setOrganizationId(organizationId);
            created.setCloudConnectionId(connectionId);
            created.setResourceId(evaluated.resourceId());
            created.setRuleId(evaluated.ruleId());
            created.setFindingType(evaluated.findingType());
            created.setSeverity(evaluated.severity());
            created.setTitle(evaluated.title());
            created.setDescription(evaluated.description());
            created.setStatus(CloudFindingStatus.OPEN);
            created.setEvidence(evaluated.evidence() == null ? Map.of() : evaluated.evidence());
            created.setFirstDetectedAt(timestamp);
            created.setLastDetectedAt(timestamp);
            created.setLastEvaluatedAt(timestamp);
            created.setResolvedAt(null);
            toSave.add(created);
        }

        if (toSave.isEmpty()) {
            return List.of();
        }
        return cloudFindingRepository.saveAll(toSave);
    }
}
