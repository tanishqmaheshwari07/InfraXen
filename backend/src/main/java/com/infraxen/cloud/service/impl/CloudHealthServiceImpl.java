package com.infraxen.cloud.service.impl;

import com.infraxen.cloud.dto.CloudHealthOverviewResponse;
import com.infraxen.cloud.dto.CloudHealthTrendsResponse;
import com.infraxen.cloud.dto.CloudHealthTrendsResponse.CloudHealthTrendPoint;
import com.infraxen.cloud.dto.CloudRiskScoreResponse;
import com.infraxen.cloud.dto.CloudRiskScoreResponse.RiskSeverityBreakdown;
import com.infraxen.cloud.entity.CloudConnection;
import com.infraxen.cloud.entity.CloudHealthSnapshot;
import com.infraxen.cloud.findings.rules.StaleInventoryRule;
import com.infraxen.cloud.repository.CloudConnectionRepository;
import com.infraxen.cloud.repository.CloudHealthSnapshotRepository;
import com.infraxen.cloud.repository.CloudResourceRepository;
import com.infraxen.cloud.service.CloudHealthService;
import com.infraxen.cloud.service.CloudRiskScoringService;
import com.infraxen.organization.service.OrganizationAuthorizationService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

@Service
public class CloudHealthServiceImpl implements CloudHealthService {

    private static final String DATA_SOURCE_SNAPSHOTS = "SUCCESSFUL_SYNC_SNAPSHOTS";
    private static final String MULTI_CONNECTION_NOTE =
            "Aggregating latest successful sync snapshots across multiple connections. "
                    + "Select a single cloud connection for exact historical risk scores.";

    private final CloudRiskScoringService cloudRiskScoringService;
    private final CloudConnectionRepository cloudConnectionRepository;
    private final CloudResourceRepository cloudResourceRepository;
    private final CloudHealthSnapshotRepository cloudHealthSnapshotRepository;
    private final OrganizationAuthorizationService authorizationService;

    public CloudHealthServiceImpl(
            CloudRiskScoringService cloudRiskScoringService,
            CloudConnectionRepository cloudConnectionRepository,
            CloudResourceRepository cloudResourceRepository) {
        this(
                cloudRiskScoringService,
                cloudConnectionRepository,
                cloudResourceRepository,
                null,
                null
        );
    }

    @Autowired
    public CloudHealthServiceImpl(
            CloudRiskScoringService cloudRiskScoringService,
            CloudConnectionRepository cloudConnectionRepository,
            CloudResourceRepository cloudResourceRepository,
            CloudHealthSnapshotRepository cloudHealthSnapshotRepository,
            OrganizationAuthorizationService authorizationService) {
        this.cloudRiskScoringService = cloudRiskScoringService;
        this.cloudConnectionRepository = cloudConnectionRepository;
        this.cloudResourceRepository = cloudResourceRepository;
        this.cloudHealthSnapshotRepository = cloudHealthSnapshotRepository;
        this.authorizationService = authorizationService;
    }

    @Override
    @Transactional(readOnly = true)
    public CloudHealthOverviewResponse getHealthOverview(
            UUID userId,
            UUID organizationId,
            UUID cloudConnectionId) {

        CloudRiskScoreResponse riskScore =
                cloudRiskScoringService.getRiskScore(userId, organizationId, cloudConnectionId);

        List<CloudConnection> scopedConnections;
        if (cloudConnectionId != null) {
            CloudConnection connection = cloudConnectionRepository
                    .findByIdAndOrganizationId(cloudConnectionId, organizationId)
                    .orElseThrow(() -> new ResponseStatusException(
                            HttpStatus.NOT_FOUND,
                            "Cloud connection not found"
                    ));
            scopedConnections = List.of(connection);
        } else {
            scopedConnections = cloudConnectionRepository.findAllByOrganizationId(organizationId);
        }

        long activeResources = 0L;
        long staleResources = 0L;
        long deletedResources = 0L;
        List<Object[]> lifecycleRows =
                cloudResourceRepository.countGroupedByLifecycleStatus(organizationId, cloudConnectionId);
        if (lifecycleRows != null) {
            for (Object[] row : lifecycleRows) {
                if (row == null || row.length < 2 || row[0] == null || row[1] == null) {
                    continue;
                }
                String status = row[0].toString();
                long count = ((Number) row[1]).longValue();
                switch (status) {
                    case "ACTIVE" -> activeResources += count;
                    case "STALE" -> staleResources += count;
                    case "DELETED" -> deletedResources += count;
                    default -> { }
                }
            }
        }

        long criticalFindings = activeCountForSeverity(riskScore, "CRITICAL");
        long highFindings = activeCountForSeverity(riskScore, "HIGH");

        OffsetDateTime now = OffsetDateTime.now();
        OffsetDateTime latestSuccessfulSyncAt = scopedConnections.stream()
                .map(CloudConnection::getLastSuccessfulSyncAt)
                .filter(Objects::nonNull)
                .max(OffsetDateTime::compareTo)
                .orElse(null);

        OffsetDateTime latestSyncAttemptAt = scopedConnections.stream()
                .map(CloudConnection::getLastSyncAttemptAt)
                .filter(Objects::nonNull)
                .max(OffsetDateTime::compareTo)
                .orElse(null);

        int staleConnections = countStaleConnections(scopedConnections, now);
        String aggregatedSyncStatus = aggregateSyncStatus(scopedConnections);
        boolean inventoryStale = staleResources > 0 || staleConnections > 0;

        return new CloudHealthOverviewResponse(
                organizationId,
                cloudConnectionId,
                riskScore.score(),
                riskScore.riskLevel(),
                riskScore.evaluatedAt(),
                activeResources,
                staleResources,
                deletedResources,
                riskScore.activeFindingCount(),
                riskScore.openFindingCount(),
                riskScore.acknowledgedFindingCount(),
                riskScore.resolvedFindingCount(),
                criticalFindings,
                highFindings,
                scopedConnections.size(),
                staleConnections,
                aggregatedSyncStatus,
                latestSuccessfulSyncAt,
                latestSyncAttemptAt,
                inventoryStale
        );
    }

    private long activeCountForSeverity(CloudRiskScoreResponse riskScore, String severity) {
        if (riskScore.breakdownBySeverity() == null) {
            return 0L;
        }
        RiskSeverityBreakdown breakdown = riskScore.breakdownBySeverity().get(severity);
        if (breakdown == null) {
            return 0L;
        }
        return breakdown.openCount() + breakdown.acknowledgedCount();
    }

    private int countStaleConnections(List<CloudConnection> connections, OffsetDateTime now) {
        int stale = 0;
        for (CloudConnection conn : connections) {
            OffsetDateTime lastSuccess = conn.getLastSuccessfulSyncAt();
            if (lastSuccess != null
                    && Duration.between(lastSuccess, now).compareTo(StaleInventoryRule.DEFAULT_STALE_THRESHOLD) > 0) {
                stale++;
            }
        }
        return stale;
    }

    private String aggregateSyncStatus(List<CloudConnection> connections) {
        if (connections.isEmpty()) {
            return "NO_CONNECTIONS";
        }
        if (connections.size() == 1) {
            String status = connections.get(0).getSyncStatus();
            return status != null && !status.isBlank() ? status : "NEVER_SYNCED";
        }

        boolean anyInProgress = false;
        boolean anyQueued = false;
        boolean anySuccess = false;
        boolean anyFailed = false;
        boolean allNeverSynced = true;

        for (CloudConnection conn : connections) {
            String status = conn.getSyncStatus();
            if (status == null || "NEVER_SYNCED".equals(status)) {
                continue;
            }
            allNeverSynced = false;
            switch (status) {
                case "IN_PROGRESS" -> anyInProgress = true;
                case "QUEUED" -> anyQueued = true;
                case "SUCCESS" -> anySuccess = true;
                case "FAILED" -> anyFailed = true;
                default -> { }
            }
        }

        if (allNeverSynced) {
            return "NEVER_SYNCED";
        }
        if (anyInProgress) {
            return "IN_PROGRESS";
        }
        if (anyQueued) {
            return "QUEUED";
        }
        if (anySuccess && anyFailed) {
            return "PARTIAL_FAILURE";
        }
        if (anyFailed) {
            return "FAILED";
        }
        if (anySuccess) {
            return "SUCCESS";
        }
        return "NEVER_SYNCED";
    }

    @Override
    @Transactional(readOnly = true)
    public CloudHealthTrendsResponse getHealthTrends(
            UUID userId,
            UUID organizationId,
            UUID cloudConnectionId,
            String range) {

        if (authorizationService != null) {
            authorizationService.requireMembership(userId, organizationId);
        }

        String normalizedRange = normalizeTrendRange(range);
        OffsetDateTime now = OffsetDateTime.now();
        OffsetDateTime from = resolveTrendRangeStart(normalizedRange, now);

        if (cloudConnectionId != null) {
            cloudConnectionRepository
                    .findByIdAndOrganizationId(cloudConnectionId, organizationId)
                    .orElseThrow(() -> new ResponseStatusException(
                            HttpStatus.NOT_FOUND,
                            "Cloud connection not found"
                    ));

            List<CloudHealthSnapshot> snapshots = cloudHealthSnapshotRepository == null
                    ? List.of()
                    : cloudHealthSnapshotRepository
                            .findAllByOrganizationIdAndCloudConnectionIdOrderByRecordedAtAsc(
                                    organizationId,
                                    cloudConnectionId
                            );

            List<CloudHealthTrendPoint> points = snapshots.stream()
                    .filter(s -> from == null || !s.getRecordedAt().isBefore(from))
                    .map(s -> toSingleConnectionPoint(s, s.getCloudConnectionId()))
                    .toList();

            return new CloudHealthTrendsResponse(
                    organizationId,
                    cloudConnectionId,
                    normalizedRange,
                    from,
                    now,
                    points.size(),
                    DATA_SOURCE_SNAPSHOTS,
                    true,
                    null,
                    points
            );
        }

        List<CloudHealthSnapshot> orgSnapshots = cloudHealthSnapshotRepository == null
                ? List.of()
                : cloudHealthSnapshotRepository.findAllByOrganizationIdOrderByRecordedAtAsc(organizationId);

        if (orgSnapshots.isEmpty()) {
            return new CloudHealthTrendsResponse(
                    organizationId,
                    null,
                    normalizedRange,
                    from,
                    now,
                    0,
                    DATA_SOURCE_SNAPSHOTS,
                    true,
                    null,
                    List.of()
            );
        }

        Set<UUID> distinctConnections = orgSnapshots.stream()
                .map(CloudHealthSnapshot::getCloudConnectionId)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());

        if (distinctConnections.size() <= 1) {
            List<CloudHealthTrendPoint> points = orgSnapshots.stream()
                    .filter(s -> from == null || !s.getRecordedAt().isBefore(from))
                    .map(s -> toSingleConnectionPoint(s, s.getCloudConnectionId()))
                    .toList();

            return new CloudHealthTrendsResponse(
                    organizationId,
                    null,
                    normalizedRange,
                    from,
                    now,
                    points.size(),
                    DATA_SOURCE_SNAPSHOTS,
                    true,
                    null,
                    points
            );
        }

        Map<UUID, CloudHealthSnapshot> latestByConnection = new LinkedHashMap<>();
        List<CloudHealthTrendPoint> aggregatedPoints = new ArrayList<>();

        for (CloudHealthSnapshot snap : orgSnapshots) {
            latestByConnection.put(snap.getCloudConnectionId(), snap);
            if (from != null && snap.getRecordedAt().isBefore(from)) {
                continue;
            }
            aggregatedPoints.add(aggregateLatestSnapshots(snap, latestByConnection));
        }

        return new CloudHealthTrendsResponse(
                organizationId,
                null,
                normalizedRange,
                from,
                now,
                aggregatedPoints.size(),
                DATA_SOURCE_SNAPSHOTS,
                false,
                MULTI_CONNECTION_NOTE,
                aggregatedPoints
        );
    }

    private String normalizeTrendRange(String rawRange) {
        if (rawRange == null || rawRange.isBlank()) {
            return "30d";
        }
        String normalized = rawRange.trim().toLowerCase(Locale.ROOT);
        return switch (normalized) {
            case "7d", "30d", "90d", "all" -> normalized;
            default -> throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Unsupported trend range. Allowed values: 7d, 30d, 90d, all"
            );
        };
    }

    private OffsetDateTime resolveTrendRangeStart(String normalizedRange, OffsetDateTime now) {
        return switch (normalizedRange) {
            case "7d" -> now.minusDays(7);
            case "30d" -> now.minusDays(30);
            case "90d" -> now.minusDays(90);
            case "all" -> null;
            default -> now.minusDays(30);
        };
    }

    private CloudHealthTrendPoint toSingleConnectionPoint(
            CloudHealthSnapshot snapshot,
            UUID connectionId) {
        return new CloudHealthTrendPoint(
                snapshot.getRecordedAt(),
                snapshot.getSyncRunId(),
                connectionId,
                snapshot.getRiskScore(),
                snapshot.getRiskLevel(),
                snapshot.getActiveResourcesCount(),
                snapshot.getStaleResourcesCount(),
                snapshot.getActiveFindingsCount(),
                snapshot.getOpenFindingsCount(),
                snapshot.getAcknowledgedFindingsCount(),
                snapshot.getResolvedFindingsCount(),
                snapshot.getCriticalFindingsCount(),
                snapshot.getHighFindingsCount(),
                snapshot.getMediumFindingsCount(),
                snapshot.getLowFindingsCount(),
                snapshot.getInfoFindingsCount()
        );
    }

    private CloudHealthTrendPoint aggregateLatestSnapshots(
            CloudHealthSnapshot triggerSnapshot,
            Map<UUID, CloudHealthSnapshot> latestByConnection) {

        long activeResources = 0L;
        long staleResources = 0L;
        long activeFindings = 0L;
        long openFindings = 0L;
        long acknowledgedFindings = 0L;
        long resolvedFindings = 0L;
        long criticalFindings = 0L;
        long highFindings = 0L;
        long mediumFindings = 0L;
        long lowFindings = 0L;
        long infoFindings = 0L;

        for (CloudHealthSnapshot latest : latestByConnection.values()) {
            activeResources += latest.getActiveResourcesCount();
            staleResources += latest.getStaleResourcesCount();
            activeFindings += latest.getActiveFindingsCount();
            openFindings += latest.getOpenFindingsCount();
            acknowledgedFindings += latest.getAcknowledgedFindingsCount();
            resolvedFindings += latest.getResolvedFindingsCount();
            criticalFindings += latest.getCriticalFindingsCount();
            highFindings += latest.getHighFindingsCount();
            mediumFindings += latest.getMediumFindingsCount();
            lowFindings += latest.getLowFindingsCount();
            infoFindings += latest.getInfoFindingsCount();
        }

        return new CloudHealthTrendPoint(
                triggerSnapshot.getRecordedAt(),
                triggerSnapshot.getSyncRunId(),
                null,
                null,
                null,
                activeResources,
                staleResources,
                activeFindings,
                openFindings,
                acknowledgedFindings,
                resolvedFindings,
                criticalFindings,
                highFindings,
                mediumFindings,
                lowFindings,
                infoFindings
        );
    }
}
