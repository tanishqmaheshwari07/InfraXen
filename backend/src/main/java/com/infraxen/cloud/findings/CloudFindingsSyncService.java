package com.infraxen.cloud.findings;

import com.infraxen.cloud.entity.CloudConnection;
import com.infraxen.cloud.entity.CloudFinding;
import com.infraxen.cloud.entity.CloudResource;
import com.infraxen.cloud.entity.CloudResourceRelationship;
import com.infraxen.cloud.entity.CloudSyncHistory;
import com.infraxen.cloud.repository.CloudConnectionRepository;
import com.infraxen.cloud.repository.CloudResourceRelationshipRepository;
import com.infraxen.cloud.repository.CloudResourceRepository;
import com.infraxen.cloud.repository.CloudSyncHistoryRepository;
import com.infraxen.cloud.service.impl.CloudHealthSnapshotService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

@Service
public class CloudFindingsSyncService {

    private static final List<String> ACTIVE_SYNC_STATUSES = List.of("QUEUED", "IN_PROGRESS");

    private final CloudConnectionRepository cloudConnectionRepository;
    private final CloudSyncHistoryRepository cloudSyncHistoryRepository;
    private final CloudResourceRepository cloudResourceRepository;
    private final CloudResourceRelationshipRepository cloudResourceRelationshipRepository;
    private final DeterministicFindingsEngine findingsEngine;
    private final CloudFindingsReconciler findingsReconciler;
    private final CloudHealthSnapshotService cloudHealthSnapshotService;

    public CloudFindingsSyncService(
            CloudConnectionRepository cloudConnectionRepository,
            CloudSyncHistoryRepository cloudSyncHistoryRepository,
            CloudResourceRepository cloudResourceRepository,
            CloudResourceRelationshipRepository cloudResourceRelationshipRepository,
            DeterministicFindingsEngine findingsEngine,
            CloudFindingsReconciler findingsReconciler) {
        this(
                cloudConnectionRepository,
                cloudSyncHistoryRepository,
                cloudResourceRepository,
                cloudResourceRelationshipRepository,
                findingsEngine,
                findingsReconciler,
                null
        );
    }

    @Autowired
    public CloudFindingsSyncService(
            CloudConnectionRepository cloudConnectionRepository,
            CloudSyncHistoryRepository cloudSyncHistoryRepository,
            CloudResourceRepository cloudResourceRepository,
            CloudResourceRelationshipRepository cloudResourceRelationshipRepository,
            DeterministicFindingsEngine findingsEngine,
            CloudFindingsReconciler findingsReconciler,
            CloudHealthSnapshotService cloudHealthSnapshotService) {
        this.cloudConnectionRepository = cloudConnectionRepository;
        this.cloudSyncHistoryRepository = cloudSyncHistoryRepository;
        this.cloudResourceRepository = cloudResourceRepository;
        this.cloudResourceRelationshipRepository = cloudResourceRelationshipRepository;
        this.findingsEngine = findingsEngine;
        this.findingsReconciler = findingsReconciler;
        this.cloudHealthSnapshotService = cloudHealthSnapshotService;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public List<CloudFinding> reconcileAfterSuccessfulSync(
            UUID organizationId,
            UUID connectionId,
            UUID syncRunId) {

        if (organizationId == null || connectionId == null || syncRunId == null) {
            return List.of();
        }

        var connectionOpt = cloudConnectionRepository
                .findByIdAndOrganizationIdForUpdate(connectionId, organizationId);
        if (connectionOpt.isEmpty()) {
            return List.of();
        }

        CloudConnection connection = connectionOpt.get();
        if (!"SUCCESS".equals(connection.getSyncStatus())) {
            return List.of();
        }

        var historyOpt = cloudSyncHistoryRepository
                .findByIdAndCloudConnectionIdAndOrganizationId(syncRunId, connectionId, organizationId);
        if (historyOpt.isEmpty()) {
            return List.of();
        }

        CloudSyncHistory history = historyOpt.get();
        if (!"SUCCESS".equals(history.getSyncStatus())) {
            return List.of();
        }

        if (connection.getLastSuccessfulSyncAt() != null
                && history.getCompletedAt() != null
                && connection.getLastSuccessfulSyncAt().isAfter(history.getCompletedAt())) {
            return List.of();
        }

        boolean hasOtherActiveRun = cloudSyncHistoryRepository
                .findAllByCloudConnectionIdAndOrganizationIdAndSyncStatusIn(
                        connectionId, organizationId, ACTIVE_SYNC_STATUSES)
                .stream()
                .anyMatch(active -> active.getId() != null && !syncRunId.equals(active.getId()));
        if (hasOtherActiveRun) {
            return List.of();
        }

        List<CloudResource> resources = cloudResourceRepository.findAllByCloudConnectionId(connectionId);
        List<CloudResourceRelationship> relationships =
                cloudResourceRelationshipRepository.findAllByOrganizationIdAndCloudConnectionId(
                        organizationId, connectionId);

        OffsetDateTime evaluatedAt = OffsetDateTime.now();
        FindingEvaluationContext context = new FindingEvaluationContext(
                connection, resources, relationships, evaluatedAt);
        List<EvaluatedFinding> evaluated = findingsEngine.evaluateContext(context);
        if (evaluated == null) {
            return List.of();
        }

        List<CloudFinding> reconciled =
                findingsReconciler.reconcile(organizationId, connectionId, evaluated, evaluatedAt);
        if (cloudHealthSnapshotService != null) {
            cloudHealthSnapshotService.recordSnapshotAfterSuccessfulSync(
                    connection,
                    syncRunId,
                    resources,
                    evaluatedAt
            );
        }
        return reconciled;
    }
}
