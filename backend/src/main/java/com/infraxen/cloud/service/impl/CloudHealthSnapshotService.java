package com.infraxen.cloud.service.impl;

import com.infraxen.cloud.dto.CloudRiskScoreResponse;
import com.infraxen.cloud.dto.CloudRiskScoreResponse.RiskSeverityBreakdown;
import com.infraxen.cloud.entity.CloudConnection;
import com.infraxen.cloud.entity.CloudFinding;
import com.infraxen.cloud.entity.CloudFindingStatus;
import com.infraxen.cloud.entity.CloudHealthSnapshot;
import com.infraxen.cloud.entity.CloudResource;
import com.infraxen.cloud.repository.CloudFindingRepository;
import com.infraxen.cloud.repository.CloudHealthSnapshotRepository;
import com.infraxen.cloud.risk.RiskScoringPolicy;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class CloudHealthSnapshotService {

    private static final List<CloudFindingStatus> ACTIVE_FINDING_STATUSES =
            List.of(CloudFindingStatus.OPEN, CloudFindingStatus.ACKNOWLEDGED);

    private final CloudHealthSnapshotRepository cloudHealthSnapshotRepository;
    private final CloudFindingRepository cloudFindingRepository;
    private final RiskScoringPolicy riskScoringPolicy;

    @Transactional
    public CloudHealthSnapshot recordSnapshotAfterSuccessfulSync(
            CloudConnection connection,
            UUID syncRunId,
            List<CloudResource> resources,
            OffsetDateTime recordedAt) {

        if (connection == null
                || connection.getId() == null
                || connection.getOrganizationId() == null
                || syncRunId == null) {
            return null;
        }

        if (cloudHealthSnapshotRepository.existsBySyncRunId(syncRunId)) {
            return null;
        }

        UUID organizationId = connection.getOrganizationId();
        UUID connectionId = connection.getId();
        OffsetDateTime timestamp = recordedAt != null ? recordedAt : OffsetDateTime.now();

        List<CloudFinding> activeFindings = cloudFindingRepository
                .findAllByOrganizationIdAndCloudConnectionIdAndStatusIn(
                        organizationId,
                        connectionId,
                        ACTIVE_FINDING_STATUSES
                );
        long resolvedFindingsCount = cloudFindingRepository
                .countByOrganizationIdAndCloudConnectionIdAndStatus(
                        organizationId,
                        connectionId,
                        CloudFindingStatus.RESOLVED
                );

        String connectionName = connection.getConnectionName() != null
                ? connection.getConnectionName()
                : connectionId.toString();

        CloudRiskScoreResponse riskScore = riskScoringPolicy.evaluate(
                organizationId,
                connectionId,
                activeFindings,
                resolvedFindingsCount,
                Map.of(connectionId, connectionName),
                timestamp
        );

        long activeResources = 0L;
        long staleResources = 0L;
        long deletedResources = 0L;
        if (resources != null) {
            for (CloudResource resource : resources) {
                if (resource == null || resource.getLifecycleStatus() == null) {
                    continue;
                }
                switch (resource.getLifecycleStatus()) {
                    case "ACTIVE" -> activeResources++;
                    case "STALE" -> staleResources++;
                    case "DELETED" -> deletedResources++;
                    default -> { }
                }
            }
        }

        CloudHealthSnapshot snapshot = new CloudHealthSnapshot();
        snapshot.setOrganizationId(organizationId);
        snapshot.setCloudConnectionId(connectionId);
        snapshot.setSyncRunId(syncRunId);
        snapshot.setRecordedAt(timestamp);
        snapshot.setRiskScore(riskScore.score());
        snapshot.setRiskLevel(riskScore.riskLevel());
        snapshot.setActiveResourcesCount(activeResources);
        snapshot.setStaleResourcesCount(staleResources);
        snapshot.setDeletedResourcesCount(deletedResources);
        snapshot.setActiveFindingsCount(riskScore.activeFindingCount());
        snapshot.setOpenFindingsCount(riskScore.openFindingCount());
        snapshot.setAcknowledgedFindingsCount(riskScore.acknowledgedFindingCount());
        snapshot.setResolvedFindingsCount(riskScore.resolvedFindingCount());
        snapshot.setCriticalFindingsCount(severityActiveCount(riskScore, "CRITICAL"));
        snapshot.setHighFindingsCount(severityActiveCount(riskScore, "HIGH"));
        snapshot.setMediumFindingsCount(severityActiveCount(riskScore, "MEDIUM"));
        snapshot.setLowFindingsCount(severityActiveCount(riskScore, "LOW"));
        snapshot.setInfoFindingsCount(severityActiveCount(riskScore, "INFO"));

        try {
            return cloudHealthSnapshotRepository.save(snapshot);
        } catch (DataIntegrityViolationException duplicateSyncRun) {
            return null;
        }
    }

    private long severityActiveCount(CloudRiskScoreResponse riskScore, String severity) {
        if (riskScore.breakdownBySeverity() == null) {
            return 0L;
        }
        RiskSeverityBreakdown breakdown = riskScore.breakdownBySeverity().get(severity);
        if (breakdown == null) {
            return 0L;
        }
        return breakdown.openCount() + breakdown.acknowledgedCount();
    }
}
