package com.infraxen.cloud.service.impl;

import com.infraxen.cloud.entity.CloudConnection;
import com.infraxen.cloud.entity.CloudResource;
import com.infraxen.cloud.entity.CloudSyncHistory;
import com.infraxen.cloud.repository.CloudConnectionRepository;
import com.infraxen.cloud.repository.CloudResourceRepository;
import com.infraxen.cloud.repository.CloudSyncHistoryRepository;
import com.infraxen.cloud.service.impl.CloudSyncPersistenceService.SyncStartResult;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class CloudSyncPersistenceServiceTest {

    @Mock
    private CloudConnectionRepository cloudConnectionRepository;

    @Mock
    private CloudResourceRepository cloudResourceRepository;

    @Mock
    private CloudSyncHistoryRepository cloudSyncHistoryRepository;

    @InjectMocks
    private CloudSyncPersistenceService syncPersistenceService;

    private UUID orgId;
    private UUID connectionId;
    private UUID userId;
    private CloudConnection activeConnection;

    @BeforeEach
    void setUp() {
        orgId = UUID.randomUUID();
        connectionId = UUID.randomUUID();
        userId = UUID.randomUUID();

        activeConnection = new CloudConnection();
        activeConnection.setId(connectionId);
        activeConnection.setOrganizationId(orgId);
        activeConnection.setStatus("ACTIVE");
        activeConnection.setSyncStatus("FAILED");
        activeConnection.setSyncError("Previous error");
    }

    @Test
    void markSyncInProgress_setsInProgressCreatesHistoryAndClearsPreviousError() {
        UUID historyId = UUID.randomUUID();
        when(cloudConnectionRepository.findByIdAndOrganizationIdForUpdate(connectionId, orgId))
                .thenReturn(Optional.of(activeConnection));
        when(cloudConnectionRepository.save(any(CloudConnection.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));
        when(cloudSyncHistoryRepository.save(any(CloudSyncHistory.class)))
                .thenAnswer(invocation -> {
                    CloudSyncHistory h = invocation.getArgument(0);
                    h.setId(historyId);
                    return h;
                });

        SyncStartResult result = syncPersistenceService.markSyncInProgress(connectionId, orgId, userId);

        assertEquals("IN_PROGRESS", result.connection().getSyncStatus());
        assertNotNull(result.connection().getLastSyncAttemptAt());
        assertNull(result.connection().getSyncError());
        assertEquals(historyId, result.syncRunId());
    }

    @Test
    void markSyncInProgress_concurrentSyncInProgress_throwsConflict() {
        activeConnection.setSyncStatus("IN_PROGRESS");
        when(cloudConnectionRepository.findByIdAndOrganizationIdForUpdate(connectionId, orgId))
                .thenReturn(Optional.of(activeConnection));

        ResponseStatusException ex = assertThrows(
                ResponseStatusException.class,
                () -> syncPersistenceService.markSyncInProgress(connectionId, orgId, userId)
        );

        assertEquals(HttpStatus.CONFLICT, ex.getStatusCode());
        verify(cloudConnectionRepository, never()).save(any());
        verifyNoInteractions(cloudSyncHistoryRepository);
    }

    @Test
    void markSyncInProgress_staleInProgressLockOlderThan15Minutes_recoversAndStartsSync() {
        activeConnection.setSyncStatus("IN_PROGRESS");
        activeConnection.setLastSyncAttemptAt(OffsetDateTime.now().minusMinutes(20));
        UUID historyId = UUID.randomUUID();

        when(cloudConnectionRepository.findByIdAndOrganizationIdForUpdate(connectionId, orgId))
                .thenReturn(Optional.of(activeConnection));
        when(cloudConnectionRepository.save(any(CloudConnection.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));
        when(cloudSyncHistoryRepository.save(any(CloudSyncHistory.class)))
                .thenAnswer(invocation -> {
                    CloudSyncHistory h = invocation.getArgument(0);
                    h.setId(historyId);
                    return h;
                });

        SyncStartResult result = syncPersistenceService.markSyncInProgress(connectionId, orgId, userId);

        assertEquals("IN_PROGRESS", result.connection().getSyncStatus());
        assertEquals(historyId, result.syncRunId());
    }

    @Test
    void markSyncInProgress_nonActiveStatusesAndMissingConnection_rejected() {
        when(cloudConnectionRepository.findByIdAndOrganizationIdForUpdate(connectionId, orgId))
                .thenReturn(Optional.empty());
        ResponseStatusException notFound = assertThrows(
                ResponseStatusException.class,
                () -> syncPersistenceService.markSyncInProgress(connectionId, orgId, userId)
        );
        assertEquals(HttpStatus.NOT_FOUND, notFound.getStatusCode());

        for (String status : List.of("PENDING", "ERROR", "DISCONNECTED")) {
            activeConnection.setStatus(status);
            when(cloudConnectionRepository.findByIdAndOrganizationIdForUpdate(connectionId, orgId))
                    .thenReturn(Optional.of(activeConnection));
            ResponseStatusException badReq = assertThrows(
                    ResponseStatusException.class,
                    () -> syncPersistenceService.markSyncInProgress(connectionId, orgId, userId)
            );
            assertEquals(HttpStatus.BAD_REQUEST, badReq.getStatusCode());
        }
    }

    @Test
    void saveDiscoveredResourcesAndMarkSuccess_reappearingStaleResourceBecomesActive() {
        UUID syncRunId = UUID.randomUUID();
        CloudResource staleResource = buildExisting("EC2_INSTANCE", "i-reappear", "STALE", OffsetDateTime.now().minusDays(2));
        CloudResource incoming = buildIncoming("EC2_INSTANCE", "i-reappear", "web-restored", "running");

        when(cloudConnectionRepository.findByIdAndOrganizationIdForUpdate(connectionId, orgId))
                .thenReturn(Optional.of(activeConnection));
        when(cloudResourceRepository.findByCloudConnectionIdAndResourceTypeAndExternalResourceId(
                connectionId, "EC2_INSTANCE", "i-reappear"))
                .thenReturn(Optional.of(staleResource));
        when(cloudResourceRepository.save(any(CloudResource.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));
        when(cloudResourceRepository.findAllByCloudConnectionId(connectionId))
                .thenReturn(List.of(staleResource));
        when(cloudConnectionRepository.save(any(CloudConnection.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));
        when(cloudSyncHistoryRepository.findByIdAndCloudConnectionIdAndOrganizationId(
                syncRunId, connectionId, orgId))
                .thenReturn(Optional.empty());

        syncPersistenceService.saveDiscoveredResourcesAndMarkSuccess(
                connectionId, orgId, syncRunId, List.of(incoming));

        assertEquals("ACTIVE", staleResource.getLifecycleStatus());
        assertEquals(syncRunId, staleResource.getLastSyncRunId());
        assertNotNull(staleResource.getLastSeenAt());
    }

    @Test
    void markSyncFailed_nullOrBlankError_usesFallbackMessage() {
        UUID syncRunId = UUID.randomUUID();
        when(cloudConnectionRepository.findByIdAndOrganizationIdForUpdate(connectionId, orgId))
                .thenReturn(Optional.of(activeConnection));
        when(cloudConnectionRepository.save(any(CloudConnection.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));
        when(cloudSyncHistoryRepository.findByIdAndCloudConnectionIdAndOrganizationId(
                syncRunId, connectionId, orgId))
                .thenReturn(Optional.empty());

        syncPersistenceService.markSyncFailed(connectionId, orgId, syncRunId, "   ");

        assertEquals("FAILED", activeConnection.getSyncStatus());
        assertEquals("Cloud resource discovery failed", activeConnection.getSyncError());
    }

    @Test
    void markSyncQueued_setsQueuedStatusAndCreatesHistory() {
        UUID historyId = UUID.randomUUID();
        when(cloudConnectionRepository.findByIdAndOrganizationIdForUpdate(connectionId, orgId))
                .thenReturn(Optional.of(activeConnection));
        when(cloudConnectionRepository.save(any(CloudConnection.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));
        when(cloudSyncHistoryRepository.save(any(CloudSyncHistory.class)))
                .thenAnswer(invocation -> {
                    CloudSyncHistory h = invocation.getArgument(0);
                    h.setId(historyId);
                    return h;
                });

        SyncStartResult result = syncPersistenceService.markSyncQueued(connectionId, orgId, userId);

        assertEquals("QUEUED", result.connection().getSyncStatus());
        assertEquals(historyId, result.syncRunId());
        assertFalse(result.alreadyCompleted());
    }

    @Test
    void claimQueuedOrStartSync_alreadyCompletedJob_returnsAlreadyCompletedTrue() {
        UUID jobId = UUID.randomUUID();
        CloudSyncHistory completed = new CloudSyncHistory();
        completed.setId(jobId);
        completed.setSyncStatus("SUCCESS");

        when(cloudSyncHistoryRepository.findByIdAndCloudConnectionIdAndOrganizationId(
                jobId, connectionId, orgId))
                .thenReturn(Optional.of(completed));

        SyncStartResult result = syncPersistenceService.claimQueuedOrStartSync(
                jobId, connectionId, orgId, userId);

        assertTrue(result.alreadyCompleted());
        assertNull(result.connection());
        verifyNoInteractions(cloudConnectionRepository);
    }

    @Test
    void saveDiscoveredResourcesAndMarkSuccess_updatesCountsAndMarksMissingStaleAndDeleted() {
        UUID syncRunId = UUID.randomUUID();
        OffsetDateTime originalCreatedAt = OffsetDateTime.now().minusDays(3);

        CloudResource existingActive = buildExisting("EC2_INSTANCE", "i-active", "ACTIVE", originalCreatedAt);
        CloudResource missingActive = buildExisting("EC2_INSTANCE", "i-gone-once", "ACTIVE", originalCreatedAt);
        CloudResource missingStale = buildExisting("VPC", "vpc-gone-twice", "STALE", originalCreatedAt);

        CloudResource incomingUpdated = buildIncoming("EC2_INSTANCE", "i-active", "new-name", "running");
        CloudResource incomingCreated = buildIncoming("S3_BUCKET", "new-bucket", "new-bucket", "ACTIVE");

        CloudSyncHistory history = new CloudSyncHistory();
        history.setId(syncRunId);
        history.setCloudConnectionId(connectionId);
        history.setOrganizationId(orgId);
        history.setSyncStatus("IN_PROGRESS");

        when(cloudConnectionRepository.findByIdAndOrganizationIdForUpdate(connectionId, orgId))
                .thenReturn(Optional.of(activeConnection));
        when(cloudResourceRepository.findByCloudConnectionIdAndResourceTypeAndExternalResourceId(
                connectionId, "EC2_INSTANCE", "i-active"))
                .thenReturn(Optional.of(existingActive));
        when(cloudResourceRepository.findByCloudConnectionIdAndResourceTypeAndExternalResourceId(
                connectionId, "S3_BUCKET", "new-bucket"))
                .thenReturn(Optional.empty());
        when(cloudResourceRepository.save(any(CloudResource.class)))
                .thenAnswer(invocation -> {
                    CloudResource r = invocation.getArgument(0);
                    if (r.getId() == null) {
                        r.setId(UUID.randomUUID());
                    }
                    return r;
                });
        when(cloudResourceRepository.findAllByCloudConnectionId(connectionId))
                .thenReturn(List.of(existingActive, missingActive, missingStale));
        when(cloudConnectionRepository.save(any(CloudConnection.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));
        when(cloudSyncHistoryRepository.findByIdAndCloudConnectionIdAndOrganizationId(
                syncRunId, connectionId, orgId))
                .thenReturn(Optional.of(history));

        List<CloudResource> saved = syncPersistenceService.saveDiscoveredResourcesAndMarkSuccess(
                connectionId, orgId, syncRunId, List.of(incomingUpdated, incomingCreated)
        );

        assertEquals(2, saved.size());
        assertEquals(originalCreatedAt, existingActive.getCreatedAt());
        assertEquals("ACTIVE", existingActive.getLifecycleStatus());
        assertEquals(syncRunId, existingActive.getLastSyncRunId());
        assertNotNull(existingActive.getLastSeenAt());

        assertEquals("STALE", missingActive.getLifecycleStatus());
        assertEquals("DELETED", missingStale.getLifecycleStatus());

        assertEquals("SUCCESS", activeConnection.getSyncStatus());
        assertNotNull(activeConnection.getLastSuccessfulSyncAt());
        assertNull(activeConnection.getSyncError());

        assertEquals("SUCCESS", history.getSyncStatus());
        assertEquals(2, history.getDiscoveredCount());
        assertEquals(1, history.getCreatedCount());
        assertEquals(1, history.getUpdatedCount());
        assertEquals(2, history.getStaleCount());
        assertNotNull(history.getCompletedAt());
    }

    @Test
    void markSyncFailed_updatesConnectionAndHistoryWithoutTouchingResources() {
        UUID syncRunId = UUID.randomUUID();
        OffsetDateTime previousSuccess = OffsetDateTime.now().minusHours(2);
        activeConnection.setLastSuccessfulSyncAt(previousSuccess);

        CloudSyncHistory history = new CloudSyncHistory();
        history.setId(syncRunId);
        history.setCloudConnectionId(connectionId);
        history.setOrganizationId(orgId);
        history.setSyncStatus("IN_PROGRESS");

        when(cloudConnectionRepository.findByIdAndOrganizationIdForUpdate(connectionId, orgId))
                .thenReturn(Optional.of(activeConnection));
        when(cloudConnectionRepository.save(any(CloudConnection.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));
        when(cloudSyncHistoryRepository.findByIdAndCloudConnectionIdAndOrganizationId(
                syncRunId, connectionId, orgId))
                .thenReturn(Optional.of(history));

        String overLong = "X".repeat(600);
        syncPersistenceService.markSyncFailed(connectionId, orgId, syncRunId, overLong);

        assertEquals("FAILED", activeConnection.getSyncStatus());
        assertEquals(500, activeConnection.getSyncError().length());
        assertEquals(previousSuccess, activeConnection.getLastSuccessfulSyncAt());
        assertEquals("FAILED", history.getSyncStatus());
        assertEquals(500, history.getErrorSummary().length());
        assertNotNull(history.getCompletedAt());
        verifyNoInteractions(cloudResourceRepository);
    }

    private CloudResource buildExisting(String type, String externalId, String lifecycleStatus, OffsetDateTime createdAt) {
        CloudResource r = new CloudResource();
        r.setId(UUID.randomUUID());
        r.setCloudConnectionId(connectionId);
        r.setProvider("AWS");
        r.setResourceType(type);
        r.setExternalResourceId(externalId);
        r.setResourceName(externalId);
        r.setLifecycleStatus(lifecycleStatus);
        r.setCreatedAt(createdAt);
        return r;
    }

    private CloudResource buildIncoming(String type, String externalId, String name, String status) {
        CloudResource r = new CloudResource();
        r.setCloudConnectionId(connectionId);
        r.setProvider("AWS");
        r.setResourceType(type);
        r.setExternalResourceId(externalId);
        r.setResourceName(name);
        r.setRegion("ap-south-1");
        r.setStatus(status);
        r.setDetails(Map.of());
        return r;
    }
}
