package com.infraxen.cloud.findings;

import com.infraxen.cloud.entity.CloudConnection;
import com.infraxen.cloud.entity.CloudFinding;
import com.infraxen.cloud.entity.CloudFindingSeverity;
import com.infraxen.cloud.entity.CloudFindingStatus;
import com.infraxen.cloud.entity.CloudResource;
import com.infraxen.cloud.entity.CloudResourceRelationship;
import com.infraxen.cloud.entity.CloudSyncHistory;
import com.infraxen.cloud.findings.rules.UnattachedEbsVolumeRule;
import com.infraxen.cloud.repository.CloudConnectionRepository;
import com.infraxen.cloud.repository.CloudFindingRepository;
import com.infraxen.cloud.repository.CloudResourceRelationshipRepository;
import com.infraxen.cloud.repository.CloudResourceRepository;
import com.infraxen.cloud.repository.CloudSyncHistoryRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CloudFindingsLifecycleTest {

    private UUID orgId;
    private UUID connectionId;
    private UUID syncRunId;
    private Map<UUID, CloudFinding> findingStore;
    private CloudFindingRepository findingRepository;
    private CloudFindingsReconciler reconciler;

    @BeforeEach
    void setUp() {
        orgId = UUID.randomUUID();
        connectionId = UUID.randomUUID();
        syncRunId = UUID.randomUUID();
        findingStore = new LinkedHashMap<>();

        findingRepository = (CloudFindingRepository) Proxy.newProxyInstance(
                CloudFindingRepository.class.getClassLoader(),
                new Class<?>[]{CloudFindingRepository.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "findAllByOrganizationIdAndCloudConnectionIdAndStatusIn" -> {
                        UUID qOrg = (UUID) args[0];
                        UUID qConn = (UUID) args[1];
                        @SuppressWarnings("unchecked")
                        Collection<CloudFindingStatus> statuses = (Collection<CloudFindingStatus>) args[2];
                        yield findingStore.values().stream()
                                .filter(f -> qOrg.equals(f.getOrganizationId())
                                        && qConn.equals(f.getCloudConnectionId())
                                        && statuses.contains(f.getStatus()))
                                .toList();
                    }
                    case "saveAll" -> {
                        @SuppressWarnings("unchecked")
                        Iterable<CloudFinding> items = (Iterable<CloudFinding>) args[0];
                        List<CloudFinding> saved = new ArrayList<>();
                        for (CloudFinding item : items) {
                            if (item.getId() == null) {
                                item.setId(UUID.randomUUID());
                            }
                            findingStore.put(item.getId(), item);
                            saved.add(item);
                        }
                        yield saved;
                    }
                    default -> throw new UnsupportedOperationException("Unexpected call: " + method.getName());
                }
        );

        reconciler = new CloudFindingsReconciler(findingRepository);
    }

    @Test
    void reconcile_createsPreventsDuplicatesPreservesFirstDetectedAndAcknowledgedAndResolves() {
        UUID volId = UUID.randomUUID();
        OffsetDateTime t1 = OffsetDateTime.now().minusHours(2);

        EvaluatedFinding f1 = new EvaluatedFinding(
                orgId, connectionId, volId,
                UnattachedEbsVolumeRule.RULE_ID,
                UnattachedEbsVolumeRule.FINDING_TYPE,
                CloudFindingSeverity.MEDIUM,
                "Potentially unattached EBS volume: vol-1",
                "Volume is available",
                Map.of("volumeId", "vol-1")
        );

        // 1. Creation + duplicate in same batch
        List<CloudFinding> created = reconciler.reconcile(orgId, connectionId, List.of(f1, f1), t1);
        assertEquals(1, created.size());
        assertEquals(1, findingStore.size());
        CloudFinding stored = created.get(0);
        assertEquals(CloudFindingStatus.OPEN, stored.getStatus());
        assertEquals(t1, stored.getFirstDetectedAt());
        assertEquals(t1, stored.getLastDetectedAt());
        assertEquals(t1, stored.getLastEvaluatedAt());
        assertNull(stored.getResolvedAt());

        // User acknowledges finding
        stored.setStatus(CloudFindingStatus.ACKNOWLEDGED);

        // 2. Recurring finding preserves firstDetectedAt and ACKNOWLEDGED status
        OffsetDateTime t2 = t1.plusHours(1);
        reconciler.reconcile(orgId, connectionId, List.of(f1), t2);
        assertEquals(1, findingStore.size());
        assertEquals(CloudFindingStatus.ACKNOWLEDGED, stored.getStatus());
        assertEquals(t1, stored.getFirstDetectedAt());
        assertEquals(t2, stored.getLastDetectedAt());
        assertEquals(t2, stored.getLastEvaluatedAt());
        assertNull(stored.getResolvedAt());

        // 3. Condition disappears -> transitions to RESOLVED
        OffsetDateTime t3 = t2.plusHours(1);
        reconciler.reconcile(orgId, connectionId, List.of(), t3);
        assertEquals(1, findingStore.size());
        assertEquals(CloudFindingStatus.RESOLVED, stored.getStatus());
        assertEquals(t1, stored.getFirstDetectedAt());
        assertEquals(t2, stored.getLastDetectedAt());
        assertEquals(t3, stored.getLastEvaluatedAt());
        assertEquals(t3, stored.getResolvedAt());
    }

    @Test
    void reconcile_enforcesOrganizationAndConnectionIsolation() {
        UUID foreignOrg = UUID.randomUUID();
        UUID foreignConn = UUID.randomUUID();
        UUID resId = UUID.randomUUID();

        EvaluatedFinding crossOrg = new EvaluatedFinding(
                foreignOrg, connectionId, resId, "RULE_A", "TYPE", CloudFindingSeverity.LOW, "t", "d", Map.of());
        EvaluatedFinding crossConn = new EvaluatedFinding(
                orgId, foreignConn, resId, "RULE_B", "TYPE", CloudFindingSeverity.LOW, "t", "d", Map.of());
        EvaluatedFinding valid = new EvaluatedFinding(
                orgId, connectionId, resId, "RULE_C", "TYPE", CloudFindingSeverity.LOW, "t", "d", Map.of());

        List<CloudFinding> saved = reconciler.reconcile(
                orgId, connectionId, List.of(crossOrg, crossConn, valid), OffsetDateTime.now());

        assertEquals(1, saved.size());
        assertEquals("RULE_C", saved.get(0).getRuleId());
        assertEquals(orgId, saved.get(0).getOrganizationId());
        assertEquals(connectionId, saved.get(0).getCloudConnectionId());
    }

    @Test
    void syncService_skipsFailedSupersededOrForeignConnectionAndPreservesExistingFindings() {
        OffsetDateTime syncCompletedAt = OffsetDateTime.now().minusMinutes(5);
        CloudConnection connection = new CloudConnection();
        connection.setId(connectionId);
        connection.setOrganizationId(orgId);
        connection.setSyncStatus("FAILED");
        connection.setLastSuccessfulSyncAt(syncCompletedAt);

        CloudSyncHistory history = new CloudSyncHistory();
        history.setId(syncRunId);
        history.setCloudConnectionId(connectionId);
        history.setOrganizationId(orgId);
        history.setSyncStatus("FAILED");
        history.setCompletedAt(syncCompletedAt);

        // Pre-existing OPEN finding that must NOT be resolved on FAILED or stale syncs
        CloudFinding existingOpen = new CloudFinding();
        existingOpen.setId(UUID.randomUUID());
        existingOpen.setOrganizationId(orgId);
        existingOpen.setCloudConnectionId(connectionId);
        existingOpen.setRuleId(UnattachedEbsVolumeRule.RULE_ID);
        existingOpen.setStatus(CloudFindingStatus.OPEN);
        findingStore.put(existingOpen.getId(), existingOpen);

        List<CloudSyncHistory> activeRuns = new ArrayList<>();

        CloudConnectionRepository connRepo = (CloudConnectionRepository) Proxy.newProxyInstance(
                CloudConnectionRepository.class.getClassLoader(),
                new Class<?>[]{CloudConnectionRepository.class},
                (proxy, method, args) -> {
                    if ("findByIdAndOrganizationIdForUpdate".equals(method.getName())) {
                        UUID cId = (UUID) args[0];
                        UUID oId = (UUID) args[1];
                        if (connectionId.equals(cId) && orgId.equals(oId)) {
                            return Optional.of(connection);
                        }
                        return Optional.empty();
                    }
                    throw new UnsupportedOperationException(method.getName());
                }
        );

        CloudSyncHistoryRepository histRepo = (CloudSyncHistoryRepository) Proxy.newProxyInstance(
                CloudSyncHistoryRepository.class.getClassLoader(),
                new Class<?>[]{CloudSyncHistoryRepository.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "findByIdAndCloudConnectionIdAndOrganizationId" -> Optional.of(history);
                    case "findAllByCloudConnectionIdAndOrganizationIdAndSyncStatusIn" -> activeRuns;
                    default -> throw new UnsupportedOperationException(method.getName());
                }
        );

        CloudResourceRepository resRepo = (CloudResourceRepository) Proxy.newProxyInstance(
                CloudResourceRepository.class.getClassLoader(),
                new Class<?>[]{CloudResourceRepository.class},
                (proxy, method, args) -> List.<CloudResource>of()
        );

        CloudResourceRelationshipRepository relRepo = (CloudResourceRelationshipRepository) Proxy.newProxyInstance(
                CloudResourceRelationshipRepository.class.getClassLoader(),
                new Class<?>[]{CloudResourceRelationshipRepository.class},
                (proxy, method, args) -> List.<CloudResourceRelationship>of()
        );

        DeterministicFindingsEngine engine = new DeterministicFindingsEngine(
                connRepo, resRepo, relRepo, List.of(new UnattachedEbsVolumeRule()));

        CloudFindingsSyncService syncService = new CloudFindingsSyncService(
                connRepo, histRepo, resRepo, relRepo, engine, reconciler);

        // 1. FAILED sync preserves existing OPEN finding
        assertTrue(syncService.reconcileAfterSuccessfulSync(orgId, connectionId, syncRunId).isEmpty());
        assertEquals(CloudFindingStatus.OPEN, existingOpen.getStatus());

        // 2. Foreign organization cannot evaluate connection
        assertTrue(syncService.reconcileAfterSuccessfulSync(UUID.randomUUID(), connectionId, syncRunId).isEmpty());
        assertEquals(CloudFindingStatus.OPEN, existingOpen.getStatus());

        // 3. Stale worker (newer run completed after this history) does not overwrite or resolve
        connection.setSyncStatus("SUCCESS");
        history.setSyncStatus("SUCCESS");
        connection.setLastSuccessfulSyncAt(syncCompletedAt.plusMinutes(2));
        assertTrue(syncService.reconcileAfterSuccessfulSync(orgId, connectionId, syncRunId).isEmpty());
        assertEquals(CloudFindingStatus.OPEN, existingOpen.getStatus());

        // 4. Another active run (QUEUED/IN_PROGRESS) prevents stale worker from mutating findings
        connection.setLastSuccessfulSyncAt(syncCompletedAt);
        CloudSyncHistory newerActive = new CloudSyncHistory();
        newerActive.setId(UUID.randomUUID());
        newerActive.setSyncStatus("IN_PROGRESS");
        activeRuns.add(newerActive);
        assertTrue(syncService.reconcileAfterSuccessfulSync(orgId, connectionId, syncRunId).isEmpty());
        assertEquals(CloudFindingStatus.OPEN, existingOpen.getStatus());

        // 5. Clean latest SUCCESS run resolves the finding when no longer detected
        activeRuns.clear();
        List<CloudFinding> resolved = syncService.reconcileAfterSuccessfulSync(orgId, connectionId, syncRunId);
        assertEquals(1, resolved.size());
        assertEquals(CloudFindingStatus.RESOLVED, existingOpen.getStatus());
        assertNotNull(existingOpen.getResolvedAt());
    }
}
