package com.infraxen.cloud.service.impl;

import com.infraxen.cloud.entity.CloudConnection;
import com.infraxen.cloud.entity.CloudResource;
import com.infraxen.cloud.entity.CloudSyncHistory;
import com.infraxen.cloud.repository.CloudConnectionRepository;
import com.infraxen.cloud.repository.CloudResourceRepository;
import com.infraxen.cloud.repository.CloudSyncHistoryRepository;

import lombok.RequiredArgsConstructor;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class CloudSyncPersistenceService {

    private static final int MAX_SYNC_ERROR_LENGTH = 500;
    private static final long STALE_IN_PROGRESS_MINUTES = 15;

    private final CloudConnectionRepository cloudConnectionRepository;
    private final CloudResourceRepository cloudResourceRepository;
    private final CloudSyncHistoryRepository cloudSyncHistoryRepository;

    public record SyncStartResult(
            CloudConnection connection,
            UUID syncRunId,
            boolean alreadyCompleted
    ) {
        public SyncStartResult(CloudConnection connection, UUID syncRunId) {
            this(connection, syncRunId, false);
        }
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public SyncStartResult markSyncQueued(
            UUID connectionId,
            UUID organizationId,
            UUID initiatedByUserId) {

        CloudConnection connection = loadActiveConnectionForSync(connectionId, organizationId);

        OffsetDateTime queuedAt = OffsetDateTime.now();
        connection.setSyncStatus("QUEUED");
        connection.setLastSyncAttemptAt(queuedAt);
        connection.setSyncError(null);
        CloudConnection savedConnection = cloudConnectionRepository.save(connection);

        CloudSyncHistory history = new CloudSyncHistory();
        history.setCloudConnectionId(savedConnection.getId());
        history.setOrganizationId(organizationId);
        history.setInitiatedByUserId(initiatedByUserId);
        history.setStartedAt(queuedAt);
        history.setSyncStatus("QUEUED");
        CloudSyncHistory savedHistory = cloudSyncHistoryRepository.save(history);

        return new SyncStartResult(savedConnection, savedHistory.getId(), false);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public SyncStartResult markSyncInProgress(
            UUID connectionId,
            UUID organizationId,
            UUID initiatedByUserId) {

        CloudConnection connection = loadActiveConnectionForSync(connectionId, organizationId);

        OffsetDateTime startedAt = OffsetDateTime.now();
        connection.setSyncStatus("IN_PROGRESS");
        connection.setLastSyncAttemptAt(startedAt);
        connection.setSyncError(null);
        CloudConnection savedConnection = cloudConnectionRepository.save(connection);

        CloudSyncHistory history = new CloudSyncHistory();
        history.setCloudConnectionId(savedConnection.getId());
        history.setOrganizationId(organizationId);
        history.setInitiatedByUserId(initiatedByUserId);
        history.setStartedAt(startedAt);
        history.setSyncStatus("IN_PROGRESS");
        CloudSyncHistory savedHistory = cloudSyncHistoryRepository.save(history);

        return new SyncStartResult(savedConnection, savedHistory.getId(), false);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public SyncStartResult claimQueuedOrStartSync(
            UUID jobId,
            UUID connectionId,
            UUID organizationId,
            UUID initiatedByUserId) {

        if (jobId == null) {
            return markSyncInProgress(connectionId, organizationId, initiatedByUserId);
        }

        var historyOpt = cloudSyncHistoryRepository
                .findByIdAndCloudConnectionIdAndOrganizationId(jobId, connectionId, organizationId);

        if (historyOpt.isPresent()) {
            CloudSyncHistory existingHistory = historyOpt.get();
            if ("SUCCESS".equals(existingHistory.getSyncStatus())
                    || "FAILED".equals(existingHistory.getSyncStatus())) {
                return new SyncStartResult(null, jobId, true);
            }
        }

        CloudConnection connection = cloudConnectionRepository
                .findByIdAndOrganizationIdForUpdate(connectionId, organizationId)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND,
                        "Cloud connection not found"
                ));

        if (!"ACTIVE".equals(connection.getStatus())) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Cloud connection must be verified before discovery"
            );
        }

        OffsetDateTime now = OffsetDateTime.now();
        connection.setSyncStatus("IN_PROGRESS");
        connection.setLastSyncAttemptAt(now);
        connection.setSyncError(null);
        CloudConnection savedConnection = cloudConnectionRepository.save(connection);

        if (historyOpt.isPresent()) {
            CloudSyncHistory history = historyOpt.get();
            history.setSyncStatus("IN_PROGRESS");
            cloudSyncHistoryRepository.save(history);
        } else {
            CloudSyncHistory history = new CloudSyncHistory();
            history.setCloudConnectionId(savedConnection.getId());
            history.setOrganizationId(organizationId);
            history.setInitiatedByUserId(initiatedByUserId);
            history.setStartedAt(now);
            history.setSyncStatus("IN_PROGRESS");
            CloudSyncHistory saved = cloudSyncHistoryRepository.save(history);
            return new SyncStartResult(savedConnection, saved.getId(), false);
        }

        return new SyncStartResult(savedConnection, jobId, false);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public List<CloudResource> saveDiscoveredResourcesAndMarkSuccess(
            UUID connectionId,
            UUID organizationId,
            UUID syncRunId,
            List<CloudResource> discoveredResources) {

        CloudConnection connection = cloudConnectionRepository
                .findByIdAndOrganizationIdForUpdate(connectionId, organizationId)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND,
                        "Cloud connection not found"
                ));

        List<CloudResource> persistedResources = new ArrayList<>();
        Set<UUID> observedResourceIds = new HashSet<>();
        OffsetDateTime syncedAt = OffsetDateTime.now();
        int createdCount = 0;
        int updatedCount = 0;

        for (CloudResource resource : discoveredResources) {
            var existingOpt = cloudResourceRepository
                    .findByCloudConnectionIdAndResourceTypeAndExternalResourceId(
                            connection.getId(),
                            resource.getResourceType(),
                            resource.getExternalResourceId()
                    );

            CloudResource target;
            if (existingOpt.isPresent()) {
                target = existingOpt.get();
                target.setResourceName(resource.getResourceName());
                target.setRegion(resource.getRegion());
                target.setStatus(resource.getStatus());
                target.setDetails(resource.getDetails());
                target.setDiscoveredAt(syncedAt);
                target.setLastSeenAt(syncedAt);
                target.setLifecycleStatus("ACTIVE");
                target.setLastSyncRunId(syncRunId);
                updatedCount++;
            } else {
                target = resource;
                target.setDiscoveredAt(syncedAt);
                target.setLastSeenAt(syncedAt);
                target.setLifecycleStatus("ACTIVE");
                target.setLastSyncRunId(syncRunId);
                createdCount++;
            }

            CloudResource saved = cloudResourceRepository.save(target);
            persistedResources.add(saved);
            if (saved.getId() != null) {
                observedResourceIds.add(saved.getId());
            }
        }

        int staleCount = 0;
        List<CloudResource> existingConnectionResources =
                cloudResourceRepository.findAllByCloudConnectionId(connection.getId());

        for (CloudResource existing : existingConnectionResources) {
            if (existing.getId() != null && observedResourceIds.contains(existing.getId())) {
                continue;
            }
            if (syncRunId != null && syncRunId.equals(existing.getLastSyncRunId())) {
                continue;
            }
            if ("ACTIVE".equals(existing.getLifecycleStatus())) {
                existing.setLifecycleStatus("STALE");
                cloudResourceRepository.save(existing);
                staleCount++;
            } else if ("STALE".equals(existing.getLifecycleStatus())) {
                existing.setLifecycleStatus("DELETED");
                cloudResourceRepository.save(existing);
                staleCount++;
            }
        }

        connection.setSyncStatus("SUCCESS");
        connection.setLastSuccessfulSyncAt(syncedAt);
        connection.setSyncError(null);
        cloudConnectionRepository.save(connection);

        if (syncRunId != null) {
            final int finalCreated = createdCount;
            final int finalUpdated = updatedCount;
            final int finalStale = staleCount;
            cloudSyncHistoryRepository
                    .findByIdAndCloudConnectionIdAndOrganizationId(syncRunId, connectionId, organizationId)
                    .ifPresent(history -> {
                        history.setSyncStatus("SUCCESS");
                        history.setCompletedAt(syncedAt);
                        history.setDiscoveredCount(discoveredResources.size());
                        history.setCreatedCount(finalCreated);
                        history.setUpdatedCount(finalUpdated);
                        history.setStaleCount(finalStale);
                        history.setErrorSummary(null);
                        cloudSyncHistoryRepository.save(history);
                    });
        }

        return persistedResources;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void markSyncFailed(
            UUID connectionId,
            UUID organizationId,
            UUID syncRunId,
            String safeError) {

        String truncatedError = truncate(safeError);
        OffsetDateTime failedAt = OffsetDateTime.now();

        cloudConnectionRepository
                .findByIdAndOrganizationIdForUpdate(connectionId, organizationId)
                .ifPresent(connection -> {
                    connection.setSyncStatus("FAILED");
                    connection.setSyncError(truncatedError);
                    cloudConnectionRepository.save(connection);
                });

        if (syncRunId != null) {
            cloudSyncHistoryRepository
                    .findByIdAndCloudConnectionIdAndOrganizationId(syncRunId, connectionId, organizationId)
                    .ifPresent(history -> {
                        if (!"SUCCESS".equals(history.getSyncStatus())) {
                            history.setSyncStatus("FAILED");
                            history.setCompletedAt(failedAt);
                            history.setErrorSummary(truncatedError);
                            cloudSyncHistoryRepository.save(history);
                        }
                    });
        }
    }

    private CloudConnection loadActiveConnectionForSync(UUID connectionId, UUID organizationId) {
        CloudConnection connection = cloudConnectionRepository
                .findByIdAndOrganizationIdForUpdate(connectionId, organizationId)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND,
                        "Cloud connection not found"
                ));

        if (!"ACTIVE".equals(connection.getStatus())) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Cloud connection must be verified before discovery"
            );
        }

        OffsetDateTime now = OffsetDateTime.now();
        if ("QUEUED".equals(connection.getSyncStatus())
                || "IN_PROGRESS".equals(connection.getSyncStatus())) {
            boolean isStaleLock = connection.getLastSyncAttemptAt() != null
                    && connection.getLastSyncAttemptAt()
                            .isBefore(now.minusMinutes(STALE_IN_PROGRESS_MINUTES));
            if (!isStaleLock) {
                throw new ResponseStatusException(
                        HttpStatus.CONFLICT,
                        "A cloud sync is already queued or in progress for this connection"
                );
            }
        }

        return connection;
    }

    private String truncate(String message) {
        if (message == null || message.isBlank()) {
            return "Cloud resource discovery failed";
        }
        String trimmed = message.trim();
        return trimmed.length() <= MAX_SYNC_ERROR_LENGTH
                ? trimmed
                : trimmed.substring(0, MAX_SYNC_ERROR_LENGTH);
    }
}
