package com.infraxen.cloud.service.impl;

import com.infraxen.cloud.controller.CloudHealthController;
import com.infraxen.cloud.dto.CloudHealthOverviewResponse;
import com.infraxen.cloud.dto.CloudHealthTrendsResponse;
import com.infraxen.cloud.entity.CloudConnection;
import com.infraxen.cloud.entity.CloudHealthSnapshot;
import com.infraxen.cloud.repository.CloudConnectionRepository;
import com.infraxen.cloud.repository.CloudHealthSnapshotRepository;
import com.infraxen.cloud.repository.CloudResourceRepository;
import com.infraxen.cloud.risk.RiskLevel;
import com.infraxen.cloud.service.CloudHealthService;
import com.infraxen.common.exception.GlobalExceptionHandler;
import com.infraxen.organization.service.OrganizationAuthorizationService;
import com.infraxen.user.entity.User;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.core.MethodParameter;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.method.annotation.AuthenticationPrincipalArgumentResolver;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.support.WebDataBinderFactory;
import org.springframework.web.context.request.NativeWebRequest;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.method.support.ModelAndViewContainer;
import org.springframework.web.server.ResponseStatusException;

import java.lang.reflect.Proxy;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class CloudHealthTrendsTest {

    @BeforeEach
    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void getHealthTrends_connectionScopedFiltersByRangeAndPreservesExactRiskScore() {
        UUID userId = UUID.randomUUID();
        UUID orgId = UUID.randomUUID();
        UUID connId = UUID.randomUUID();
        OffsetDateTime now = OffsetDateTime.now();

        CloudConnection conn = new CloudConnection();
        conn.setId(connId);
        conn.setOrganizationId(orgId);

        CloudHealthSnapshot oldSnap = snapshot(orgId, connId, now.minusDays(45), 60, RiskLevel.HIGH, 5, 1, 2);
        CloudHealthSnapshot recentSnap1 = snapshot(orgId, connId, now.minusDays(5), 35, RiskLevel.MODERATE, 3, 0, 1);
        CloudHealthSnapshot recentSnap2 = snapshot(orgId, connId, now.minusDays(1), 15, RiskLevel.LOW, 1, 0, 0);

        CloudHealthServiceImpl service = buildService(
                List.of(conn),
                List.of(oldSnap, recentSnap1, recentSnap2)
        );

        CloudHealthTrendsResponse thirtyDays = service.getHealthTrends(userId, orgId, connId, "30d");
        assertEquals("30d", thirtyDays.range());
        assertEquals(2, thirtyDays.checkpointCount());
        assertTrue(thirtyDays.riskScoreAvailable());
        assertNull(thirtyDays.scopeNote());
        assertEquals("SUCCESSFUL_SYNC_SNAPSHOTS", thirtyDays.dataSource());
        assertEquals(35, thirtyDays.points().get(0).riskScore());
        assertEquals(15, thirtyDays.points().get(1).riskScore());

        CloudHealthTrendsResponse allTime = service.getHealthTrends(userId, orgId, connId, "all");
        assertEquals("all", allTime.range());
        assertNull(allTime.from());
        assertEquals(3, allTime.checkpointCount());
        assertEquals(60, allTime.points().get(0).riskScore());
    }

    @Test
    void getHealthTrends_multiConnectionOrgWideAggregatesCountsAndOmitsIncomparableRiskScore() {
        UUID userId = UUID.randomUUID();
        UUID orgId = UUID.randomUUID();
        UUID connA = UUID.randomUUID();
        UUID connB = UUID.randomUUID();
        OffsetDateTime now = OffsetDateTime.now();

        CloudHealthSnapshot snapA1 = snapshot(orgId, connA, now.minusDays(10), 40, RiskLevel.MODERATE, 2, 0, 1);
        CloudHealthSnapshot snapB1 = snapshot(orgId, connB, now.minusDays(4), 70, RiskLevel.CRITICAL, 4, 1, 2);
        CloudHealthSnapshot snapA2 = snapshot(orgId, connA, now.minusDays(1), 20, RiskLevel.MODERATE, 1, 0, 0);

        CloudHealthServiceImpl service = buildService(
                List.of(),
                List.of(snapA1, snapB1, snapA2)
        );

        CloudHealthTrendsResponse trends = service.getHealthTrends(userId, orgId, null, "30d");
        assertEquals(3, trends.checkpointCount());
        assertFalse(trends.riskScoreAvailable());
        assertNotNull(trends.scopeNote());

        // Checkpoint 1: only connA synced
        assertNull(trends.points().get(0).riskScore());
        assertEquals(2L, trends.points().get(0).activeFindingsCount());

        // Checkpoint 2: connA (2) + connB (4) = 6 active findings
        assertEquals(6L, trends.points().get(1).activeFindingsCount());
        assertEquals(1L, trends.points().get(1).criticalFindingsCount());

        // Checkpoint 3: connA updated (1) + connB carried forward (4) = 5 active findings
        assertEquals(5L, trends.points().get(2).activeFindingsCount());
        assertEquals(1L, trends.points().get(2).criticalFindingsCount());
    }

    @Test
    void getHealthTrends_invalidRangeAndCrossTenantConnectionRejected() {
        UUID userId = UUID.randomUUID();
        UUID orgId = UUID.randomUUID();
        CloudHealthServiceImpl service = buildService(List.of(), List.of());

        ResponseStatusException badRange = assertThrows(
                ResponseStatusException.class,
                () -> service.getHealthTrends(userId, orgId, null, "180d")
        );
        assertEquals(HttpStatus.BAD_REQUEST, badRange.getStatusCode());

        ResponseStatusException missingConn = assertThrows(
                ResponseStatusException.class,
                () -> service.getHealthTrends(userId, orgId, UUID.randomUUID(), "30d")
        );
        assertEquals(HttpStatus.NOT_FOUND, missingConn.getStatusCode());
    }

    @Test
    void controller_trendsEndpointEnforcesAuthAndReturnsTrends() throws Exception {
        UUID orgId = UUID.randomUUID();
        UUID userId = UUID.randomUUID();

        CloudHealthController unauthController = new CloudHealthController(new CloudHealthService() {
            @Override
            public CloudHealthOverviewResponse getHealthOverview(UUID u, UUID o, UUID c) {
                return null;
            }
        });
        MockMvc unauthMvc = MockMvcBuilders.standaloneSetup(unauthController)
                .setControllerAdvice(new GlobalExceptionHandler())
                .setCustomArgumentResolvers(new AuthenticationPrincipalArgumentResolver())
                .build();
        unauthMvc.perform(get("/api/v1/organizations/{organizationId}/health/trends", orgId))
                .andExpect(status().isUnauthorized());

        CloudHealthTrendsResponse sampleResponse = new CloudHealthTrendsResponse(
                orgId,
                null,
                "7d",
                OffsetDateTime.now().minusDays(7),
                OffsetDateTime.now(),
                1,
                "SUCCESSFUL_SYNC_SNAPSHOTS",
                true,
                null,
                List.of(new CloudHealthTrendsResponse.CloudHealthTrendPoint(
                        OffsetDateTime.now(),
                        UUID.randomUUID(),
                        UUID.randomUUID(),
                        25,
                        RiskLevel.MODERATE,
                        10,
                        0,
                        2,
                        2,
                        0,
                        1,
                        0,
                        1,
                        1,
                        0,
                        0
                ))
        );

        CloudHealthService stubService = new CloudHealthService() {
            @Override
            public CloudHealthOverviewResponse getHealthOverview(UUID u, UUID o, UUID c) {
                return null;
            }

            @Override
            public CloudHealthTrendsResponse getHealthTrends(UUID u, UUID o, UUID c, String range) {
                return sampleResponse;
            }
        };

        User user = new User();
        user.setId(userId);
        MockMvc authMvc = MockMvcBuilders.standaloneSetup(new CloudHealthController(stubService))
                .setControllerAdvice(new GlobalExceptionHandler())
                .setCustomArgumentResolvers(new HandlerMethodArgumentResolver() {
                    @Override
                    public boolean supportsParameter(MethodParameter parameter) {
                        return parameter.getParameterType().isAssignableFrom(User.class);
                    }

                    @Override
                    public Object resolveArgument(
                            MethodParameter parameter,
                            ModelAndViewContainer mavContainer,
                            NativeWebRequest webRequest,
                            WebDataBinderFactory binderFactory) {
                        return user;
                    }
                })
                .build();

        authMvc.perform(get("/api/v1/organizations/{organizationId}/health/trends", orgId)
                        .param("range", "7d"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.organizationId").value(orgId.toString()))
                .andExpect(jsonPath("$.range").value("7d"))
                .andExpect(jsonPath("$.checkpointCount").value(1))
                .andExpect(jsonPath("$.points[0].riskScore").value(25));
    }

    private CloudHealthSnapshot snapshot(
            UUID orgId,
            UUID connId,
            OffsetDateTime recordedAt,
            int score,
            RiskLevel level,
            long activeFindings,
            long critical,
            long high) {
        CloudHealthSnapshot snap = new CloudHealthSnapshot();
        snap.setId(UUID.randomUUID());
        snap.setOrganizationId(orgId);
        snap.setCloudConnectionId(connId);
        snap.setSyncRunId(UUID.randomUUID());
        snap.setRecordedAt(recordedAt);
        snap.setRiskScore(score);
        snap.setRiskLevel(level);
        snap.setActiveResourcesCount(12);
        snap.setStaleResourcesCount(0);
        snap.setActiveFindingsCount(activeFindings);
        snap.setOpenFindingsCount(activeFindings);
        snap.setAcknowledgedFindingsCount(0);
        snap.setResolvedFindingsCount(1);
        snap.setCriticalFindingsCount(critical);
        snap.setHighFindingsCount(high);
        return snap;
    }

    private CloudHealthServiceImpl buildService(
            List<CloudConnection> connections,
            List<CloudHealthSnapshot> snapshots) {
        CloudConnectionRepository connRepo = (CloudConnectionRepository) Proxy.newProxyInstance(
                CloudConnectionRepository.class.getClassLoader(),
                new Class<?>[]{CloudConnectionRepository.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "findByIdAndOrganizationId" -> {
                        UUID qConn = (UUID) args[0];
                        UUID qOrg = (UUID) args[1];
                        yield connections.stream()
                                .filter(c -> qConn.equals(c.getId()) && qOrg.equals(c.getOrganizationId()))
                                .findFirst();
                    }
                    default -> throw new UnsupportedOperationException(method.getName());
                }
        );

        CloudResourceRepository resRepo = (CloudResourceRepository) Proxy.newProxyInstance(
                CloudResourceRepository.class.getClassLoader(),
                new Class<?>[]{CloudResourceRepository.class},
                (proxy, method, args) -> List.of()
        );

        CloudHealthSnapshotRepository snapRepo = (CloudHealthSnapshotRepository) Proxy.newProxyInstance(
                CloudHealthSnapshotRepository.class.getClassLoader(),
                new Class<?>[]{CloudHealthSnapshotRepository.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "findAllByOrganizationIdOrderByRecordedAtAsc" -> {
                        UUID qOrg = (UUID) args[0];
                        yield snapshots.stream()
                                .filter(s -> qOrg.equals(s.getOrganizationId()))
                                .sorted(Comparator.comparing(CloudHealthSnapshot::getRecordedAt))
                                .toList();
                    }
                    case "findAllByOrganizationIdAndCloudConnectionIdOrderByRecordedAtAsc" -> {
                        UUID qOrg = (UUID) args[0];
                        UUID qConn = (UUID) args[1];
                        yield snapshots.stream()
                                .filter(s -> qOrg.equals(s.getOrganizationId())
                                        && qConn.equals(s.getCloudConnectionId()))
                                .sorted(Comparator.comparing(CloudHealthSnapshot::getRecordedAt))
                                .toList();
                    }
                    default -> throw new UnsupportedOperationException(method.getName());
                }
        );

        OrganizationAuthorizationService authService = (OrganizationAuthorizationService) Proxy.newProxyInstance(
                OrganizationAuthorizationService.class.getClassLoader(),
                new Class<?>[]{OrganizationAuthorizationService.class},
                (proxy, method, args) -> null
        );

        return new CloudHealthServiceImpl(
                (u, o, c) -> null,
                connRepo,
                resRepo,
                snapRepo,
                authService
        );
    }
}
