package com.infraxen.cloud.service.impl;

import com.infraxen.cloud.entity.CloudConnection;
import com.infraxen.cloud.entity.CloudFinding;
import com.infraxen.cloud.entity.CloudFindingSeverity;
import com.infraxen.cloud.entity.CloudFindingStatus;
import com.infraxen.cloud.entity.CloudHealthSnapshot;
import com.infraxen.cloud.entity.CloudResource;
import com.infraxen.cloud.repository.CloudFindingRepository;
import com.infraxen.cloud.repository.CloudHealthSnapshotRepository;
import com.infraxen.cloud.risk.RiskLevel;
import com.infraxen.cloud.risk.RiskScoringPolicy;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;

import java.lang.reflect.Proxy;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

class CloudHealthSnapshotServiceTest {

    private UUID orgId;
    private UUID connId;
    private Map<UUID, CloudHealthSnapshot> snapshotStore;
    private List<CloudFinding> findingStore;
    private CloudHealthSnapshotService snapshotService;

    @BeforeEach
    void setUp() {
        orgId = UUID.randomUUID();
        connId = UUID.randomUUID();
        snapshotStore = new LinkedHashMap<>();
        findingStore = new ArrayList<>();

        CloudHealthSnapshotRepository snapshotRepo = (CloudHealthSnapshotRepository) Proxy.newProxyInstance(
                CloudHealthSnapshotRepository.class.getClassLoader(),
                new Class<?>[]{CloudHealthSnapshotRepository.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "existsBySyncRunId" -> {
                        UUID syncRunId = (UUID) args[0];
                        yield snapshotStore.values().stream()
                                .anyMatch(s -> syncRunId.equals(s.getSyncRunId()));
                    }
                    case "save" -> {
                        CloudHealthSnapshot snap = (CloudHealthSnapshot) args[0];
                        boolean dup = snapshotStore.values().stream()
                                .anyMatch(s -> snap.getSyncRunId().equals(s.getSyncRunId()));
                        if (dup) {
                            throw new DataIntegrityViolationException("uk_chs_sync_run");
                        }
                        if (snap.getId() == null) {
                            snap.setId(UUID.randomUUID());
                        }
                        snapshotStore.put(snap.getId(), snap);
                        yield snap;
                    }
                    default -> throw new UnsupportedOperationException(method.getName());
                }
        );

        CloudFindingRepository findingRepo = (CloudFindingRepository) Proxy.newProxyInstance(
                CloudFindingRepository.class.getClassLoader(),
                new Class<?>[]{CloudFindingRepository.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "findAllByOrganizationIdAndCloudConnectionIdAndStatusIn" -> {
                        UUID qOrg = (UUID) args[0];
                        UUID qConn = (UUID) args[1];
                        @SuppressWarnings("unchecked")
                        Collection<CloudFindingStatus> statuses = (Collection<CloudFindingStatus>) args[2];
                        yield findingStore.stream()
                                .filter(f -> qOrg.equals(f.getOrganizationId())
                                        && qConn.equals(f.getCloudConnectionId())
                                        && statuses.contains(f.getStatus()))
                                .toList();
                    }
                    case "countByOrganizationIdAndCloudConnectionIdAndStatus" -> {
                        UUID qOrg = (UUID) args[0];
                        UUID qConn = (UUID) args[1];
                        CloudFindingStatus status = (CloudFindingStatus) args[2];
                        yield findingStore.stream()
                                .filter(f -> qOrg.equals(f.getOrganizationId())
                                        && qConn.equals(f.getCloudConnectionId())
                                        && status == f.getStatus())
                                .count();
                    }
                    default -> throw new UnsupportedOperationException(method.getName());
                }
        );

        snapshotService = new CloudHealthSnapshotService(
                snapshotRepo,
                findingRepo,
                new RiskScoringPolicy()
        );
    }

    @Test
    void recordSnapshot_capturesExactCountsAndPreventsDuplicateSyncRunCheckpoints() {
        CloudConnection conn = new CloudConnection();
        conn.setId(connId);
        conn.setOrganizationId(orgId);
        conn.setConnectionName("AWS Prod");

        UUID syncRunId = UUID.randomUUID();
        OffsetDateTime recordedAt = OffsetDateTime.now().minusMinutes(5);

        CloudResource activeRes1 = new CloudResource();
        activeRes1.setLifecycleStatus("ACTIVE");
        CloudResource activeRes2 = new CloudResource();
        activeRes2.setLifecycleStatus("ACTIVE");
        CloudResource staleRes = new CloudResource();
        staleRes.setLifecycleStatus("STALE");

        CloudFinding openHigh = new CloudFinding();
        openHigh.setId(UUID.randomUUID());
        openHigh.setOrganizationId(orgId);
        openHigh.setCloudConnectionId(connId);
        openHigh.setResourceId(UUID.randomUUID());
        openHigh.setRuleId("EC2_PUBLIC_EXPOSURE_PATH");
        openHigh.setFindingType("NETWORK_EXPOSURE");
        openHigh.setSeverity(CloudFindingSeverity.HIGH);
        openHigh.setStatus(CloudFindingStatus.OPEN);

        CloudFinding ackMedium = new CloudFinding();
        ackMedium.setId(UUID.randomUUID());
        ackMedium.setOrganizationId(orgId);
        ackMedium.setCloudConnectionId(connId);
        ackMedium.setResourceId(UUID.randomUUID());
        ackMedium.setRuleId("EBS_POTENTIALLY_UNATTACHED");
        ackMedium.setFindingType("COST_OBSERVATION");
        ackMedium.setSeverity(CloudFindingSeverity.MEDIUM);
        ackMedium.setStatus(CloudFindingStatus.ACKNOWLEDGED);

        CloudFinding resolvedLow = new CloudFinding();
        resolvedLow.setId(UUID.randomUUID());
        resolvedLow.setOrganizationId(orgId);
        resolvedLow.setCloudConnectionId(connId);
        resolvedLow.setResourceId(UUID.randomUUID());
        resolvedLow.setRuleId("ENI_POTENTIALLY_UNUSED");
        resolvedLow.setFindingType("UNUSED_RESOURCE");
        resolvedLow.setSeverity(CloudFindingSeverity.LOW);
        resolvedLow.setStatus(CloudFindingStatus.RESOLVED);

        findingStore.addAll(List.of(openHigh, ackMedium, resolvedLow));

        CloudHealthSnapshot saved = snapshotService.recordSnapshotAfterSuccessfulSync(
                conn,
                syncRunId,
                List.of(activeRes1, activeRes2, staleRes),
                recordedAt
        );

        assertNotNull(saved);
        assertEquals(orgId, saved.getOrganizationId());
        assertEquals(connId, saved.getCloudConnectionId());
        assertEquals(syncRunId, saved.getSyncRunId());
        assertEquals(recordedAt, saved.getRecordedAt());
        assertEquals(2L, saved.getActiveResourcesCount());
        assertEquals(1L, saved.getStaleResourcesCount());
        assertEquals(0L, saved.getDeletedResourcesCount());
        assertEquals(2L, saved.getActiveFindingsCount());
        assertEquals(1L, saved.getOpenFindingsCount());
        assertEquals(1L, saved.getAcknowledgedFindingsCount());
        assertEquals(1L, saved.getResolvedFindingsCount());
        assertEquals(1L, saved.getHighFindingsCount());
        assertEquals(1L, saved.getMediumFindingsCount());
        assertEquals(0L, saved.getCriticalFindingsCount());
        assertEquals(RiskLevel.HIGH, saved.getRiskLevel());
        // HIGH(35) + MEDIUM(15 * 0.5) = 42.5 -> 100 * 42.5 / 92.5 = 45.94 -> 46
        assertEquals(46, saved.getRiskScore());

        // Duplicate syncRunId must be ignored idempotently
        CloudHealthSnapshot duplicate = snapshotService.recordSnapshotAfterSuccessfulSync(
                conn,
                syncRunId,
                List.of(activeRes1),
                recordedAt.plusSeconds(10)
        );
        assertNull(duplicate);
        assertEquals(1, snapshotStore.size());
    }
}
