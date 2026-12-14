package com.infraxen.cloud.service.impl;

import com.infraxen.cloud.dto.CloudHealthOverviewResponse;
import com.infraxen.cloud.dto.CloudRiskScoreResponse;
import com.infraxen.cloud.dto.CloudRiskScoreResponse.RiskSeverityBreakdown;
import com.infraxen.cloud.entity.CloudConnection;
import com.infraxen.cloud.repository.CloudConnectionRepository;
import com.infraxen.cloud.repository.CloudResourceRepository;
import com.infraxen.cloud.risk.RiskLevel;
import com.infraxen.cloud.service.CloudRiskScoringService;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.lang.reflect.Proxy;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CloudHealthServiceImplTest {

    @Test
    void getHealthOverview_orgWideAggregatesCountsSyncAndStaleness() {
        UUID userId = UUID.randomUUID();
        UUID orgId = UUID.randomUUID();
        OffsetDateTime now = OffsetDateTime.now();

        CloudConnection conn1 = new CloudConnection();
        conn1.setId(UUID.randomUUID());
        conn1.setOrganizationId(orgId);
        conn1.setConnectionName("AWS Prod");
        conn1.setSyncStatus("SUCCESS");
        conn1.setLastSuccessfulSyncAt(now.minusHours(2));
        conn1.setLastSyncAttemptAt(now.minusHours(2));

        CloudConnection conn2 = new CloudConnection();
        conn2.setId(UUID.randomUUID());
        conn2.setOrganizationId(orgId);
        conn2.setConnectionName("AWS Legacy");
        conn2.setSyncStatus("FAILED");
        conn2.setLastSuccessfulSyncAt(now.minusHours(30));
        conn2.setLastSyncAttemptAt(now.minusMinutes(10));

        CloudRiskScoreResponse riskScore = new CloudRiskScoreResponse(
                orgId, null, 64, RiskLevel.HIGH, now,
                90.0, 88.0, 5, 4, 1, 2,
                Map.of(
                        "CRITICAL", new RiskSeverityBreakdown(1, 0, 70.0, 70.0),
                        "HIGH", new RiskSeverityBreakdown(1, 1, 52.5, 52.5)
                ),
                Map.of(), List.of(), List.of()
        );

        CloudHealthServiceImpl service = new CloudHealthServiceImpl(
                (u, o, c) -> riskScore,
                connectionRepo(List.of(conn1, conn2), null),
                resourceRepo(List.of(
                        new Object[]{"ACTIVE", 42L},
                        new Object[]{"STALE", 3L},
                        new Object[]{"DELETED", 5L}
                ))
        );

        CloudHealthOverviewResponse result = service.getHealthOverview(userId, orgId, null);

        assertEquals(orgId, result.organizationId());
        assertNull(result.cloudConnectionId());
        assertEquals(64, result.riskScore());
        assertEquals(RiskLevel.HIGH, result.riskLevel());
        assertEquals(42L, result.activeResourcesCount());
        assertEquals(3L, result.staleResourcesCount());
        assertEquals(5L, result.deletedResourcesCount());
        assertEquals(5L, result.activeFindingsCount());
        assertEquals(4L, result.openFindingsCount());
        assertEquals(1L, result.acknowledgedFindingsCount());
        assertEquals(2L, result.resolvedFindingsCount());
        assertEquals(1L, result.criticalFindingsCount());
        assertEquals(2L, result.highFindingsCount());
        assertEquals(2, result.connectionCount());
        assertEquals(1, result.staleConnectionCount());
        assertEquals("PARTIAL_FAILURE", result.syncStatus());
        assertEquals(conn1.getLastSuccessfulSyncAt(), result.lastSuccessfulSyncAt());
        assertEquals(conn2.getLastSyncAttemptAt(), result.lastSyncAttemptAt());
        assertTrue(result.inventoryStale());
    }

    @Test
    void getHealthOverview_connectionScopedAndNoConnectionsState() {
        UUID userId = UUID.randomUUID();
        UUID orgId = UUID.randomUUID();
        UUID connId = UUID.randomUUID();
        OffsetDateTime now = OffsetDateTime.now();

        CloudConnection conn = new CloudConnection();
        conn.setId(connId);
        conn.setOrganizationId(orgId);
        conn.setConnectionName("AWS Sandbox");
        conn.setSyncStatus("SUCCESS");
        conn.setLastSuccessfulSyncAt(now.minusMinutes(15));
        conn.setLastSyncAttemptAt(now.minusMinutes(15));

        CloudRiskScoreResponse zeroRisk = new CloudRiskScoreResponse(
                orgId, connId, 0, RiskLevel.LOW, now,
                0.0, 0.0, 0, 0, 0, 0,
                Map.of(), Map.of(), List.of(), List.of()
        );

        CloudHealthServiceImpl connService = new CloudHealthServiceImpl(
                (u, o, c) -> zeroRisk,
                connectionRepo(List.of(conn), conn),
                resourceRepo(List.<Object[]>of(new Object[]{"ACTIVE", 12L}))
        );

        CloudHealthOverviewResponse connRes = connService.getHealthOverview(userId, orgId, connId);
        assertEquals(connId, connRes.cloudConnectionId());
        assertEquals(12L, connRes.activeResourcesCount());
        assertEquals(1, connRes.connectionCount());
        assertEquals("SUCCESS", connRes.syncStatus());
        assertFalse(connRes.inventoryStale());

        // No connections state
        CloudHealthServiceImpl emptyService = new CloudHealthServiceImpl(
                (u, o, c) -> zeroRisk,
                connectionRepo(List.of(), null),
                resourceRepo(List.of())
        );
        CloudHealthOverviewResponse emptyRes = emptyService.getHealthOverview(userId, orgId, null);
        assertEquals(0, emptyRes.connectionCount());
        assertEquals("NO_CONNECTIONS", emptyRes.syncStatus());
        assertFalse(emptyRes.inventoryStale());
    }

    @Test
    void getHealthOverview_enforcesMembershipAndCrossOrgConnection404() {
        UUID userId = UUID.randomUUID();
        UUID orgId = UUID.randomUUID();
        UUID foreignConnId = UUID.randomUUID();

        CloudRiskScoringService rejectingRiskService = (u, o, c) -> {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Cloud connection not found");
        };

        CloudHealthServiceImpl service = new CloudHealthServiceImpl(
                rejectingRiskService,
                connectionRepo(List.of(), null),
                resourceRepo(List.of())
        );

        ResponseStatusException ex = assertThrows(
                ResponseStatusException.class,
                () -> service.getHealthOverview(userId, orgId, foreignConnId)
        );
        assertEquals(HttpStatus.NOT_FOUND, ex.getStatusCode());
    }

    private CloudConnectionRepository connectionRepo(List<CloudConnection> orgConnections, CloudConnection single) {
        return (CloudConnectionRepository) Proxy.newProxyInstance(
                CloudConnectionRepository.class.getClassLoader(),
                new Class<?>[]{CloudConnectionRepository.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "findAllByOrganizationId" -> orgConnections;
                    case "findByIdAndOrganizationId" -> Optional.ofNullable(single);
                    default -> throw new UnsupportedOperationException(method.getName());
                }
        );
    }

    private CloudResourceRepository resourceRepo(List<Object[]> rows) {
        return (CloudResourceRepository) Proxy.newProxyInstance(
                CloudResourceRepository.class.getClassLoader(),
                new Class<?>[]{CloudResourceRepository.class},
                (proxy, method, args) -> {
                    if ("countGroupedByLifecycleStatus".equals(method.getName())) {
                        return rows;
                    }
                    throw new UnsupportedOperationException(method.getName());
                }
        );
    }
}
