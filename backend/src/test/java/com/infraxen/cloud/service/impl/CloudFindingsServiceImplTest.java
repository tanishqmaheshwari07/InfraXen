package com.infraxen.cloud.service.impl;

import com.infraxen.cloud.dto.CloudFindingResponse;
import com.infraxen.cloud.dto.CloudFindingSummaryResponse;
import com.infraxen.cloud.dto.PagedResponse;
import com.infraxen.cloud.dto.RemediationImpactResponse;
import com.infraxen.cloud.dto.RemediationPlanResponse;
import com.infraxen.cloud.dto.RemediationRecommendationResponse;
import com.infraxen.cloud.remediation.AnalysisCompleteness;
import com.infraxen.cloud.remediation.ImpactLevel;
import com.infraxen.cloud.remediation.RemediationPriority;
import com.infraxen.cloud.remediation.RemediationSafetyLevel;
import com.infraxen.cloud.entity.CloudConnection;
import com.infraxen.cloud.entity.CloudFinding;
import com.infraxen.cloud.entity.CloudFindingSeverity;
import com.infraxen.cloud.entity.CloudFindingStatus;
import com.infraxen.cloud.entity.CloudResource;
import com.infraxen.cloud.repository.CloudConnectionRepository;
import com.infraxen.cloud.repository.CloudFindingRepository;
import com.infraxen.cloud.repository.CloudResourceRepository;
import com.infraxen.common.exception.ResourceNotFoundException;
import com.infraxen.organization.entity.OrganizationRole;
import com.infraxen.organization.security.OrganizationContext;
import com.infraxen.organization.service.OrganizationAuthorizationService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.lang.reflect.Proxy;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

class CloudFindingsServiceImplTest {

    private UUID userId;
    private UUID orgId;
    private UUID connectionId;
    private UUID resourceId;
    private UUID findingId;
    private OrganizationRole currentRole;
    private CloudFinding storedFinding;
    private CloudFindingsServiceImpl service;

    @BeforeEach
    void setUp() {
        userId = UUID.randomUUID();
        orgId = UUID.randomUUID();
        connectionId = UUID.randomUUID();
        resourceId = UUID.randomUUID();
        findingId = UUID.randomUUID();
        currentRole = OrganizationRole.ADMIN;

        OffsetDateTime now = OffsetDateTime.now();
        storedFinding = new CloudFinding();
        storedFinding.setId(findingId);
        storedFinding.setOrganizationId(orgId);
        storedFinding.setCloudConnectionId(connectionId);
        storedFinding.setResourceId(resourceId);
        storedFinding.setRuleId("EBS_POTENTIALLY_UNATTACHED");
        storedFinding.setFindingType("COST_OBSERVATION");
        storedFinding.setSeverity(CloudFindingSeverity.MEDIUM);
        storedFinding.setTitle("Potentially unattached EBS volume: vol-123");
        storedFinding.setDescription("Review volume before manual action.");
        storedFinding.setStatus(CloudFindingStatus.OPEN);
        storedFinding.setEvidence(Map.of("volumeId", "vol-123"));
        storedFinding.setFirstDetectedAt(now.minusHours(3));
        storedFinding.setLastDetectedAt(now);
        storedFinding.setLastEvaluatedAt(now);
        storedFinding.setCreatedAt(now.minusHours(3));
        storedFinding.setUpdatedAt(now);

        CloudFindingRepository findingRepo = (CloudFindingRepository) Proxy.newProxyInstance(
                CloudFindingRepository.class.getClassLoader(),
                new Class<?>[]{CloudFindingRepository.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "findOrganizationFindings" -> {
                        Pageable pageable = (Pageable) args[7];
                        yield new PageImpl<>(List.of(storedFinding), pageable, 1);
                    }
                    case "findByIdAndOrganizationId" -> {
                        UUID fId = (UUID) args[0];
                        UUID oId = (UUID) args[1];
                        if (findingId.equals(fId) && orgId.equals(oId)) {
                            yield Optional.of(storedFinding);
                        }
                        yield Optional.empty();
                    }
                    case "save" -> args[0];
                    case "countGroupedByStatus" -> List.<Object[]>of(
                            new Object[]{CloudFindingStatus.OPEN, 2L},
                            new Object[]{CloudFindingStatus.RESOLVED, 1L}
                    );
                    case "countGroupedBySeverity" -> List.<Object[]>of(
                            new Object[]{CloudFindingSeverity.MEDIUM, 2L},
                            new Object[]{CloudFindingSeverity.INFO, 1L}
                    );
                    default -> throw new UnsupportedOperationException(method.getName());
                }
        );

        CloudConnectionRepository connRepo = (CloudConnectionRepository) Proxy.newProxyInstance(
                CloudConnectionRepository.class.getClassLoader(),
                new Class<?>[]{CloudConnectionRepository.class},
                (proxy, method, args) -> {
                    if ("findByIdAndOrganizationId".equals(method.getName())) {
                        UUID cId = (UUID) args[0];
                        UUID oId = (UUID) args[1];
                        if (connectionId.equals(cId) && orgId.equals(oId)) {
                            CloudConnection c = new CloudConnection();
                            c.setId(connectionId);
                            c.setOrganizationId(orgId);
                            return Optional.of(c);
                        }
                        return Optional.empty();
                    }
                    throw new UnsupportedOperationException(method.getName());
                }
        );

        CloudResourceRepository resRepo = (CloudResourceRepository) Proxy.newProxyInstance(
                CloudResourceRepository.class.getClassLoader(),
                new Class<?>[]{CloudResourceRepository.class},
                (proxy, method, args) -> {
                    if ("findByIdAndOrganizationId".equals(method.getName())) {
                        UUID rId = (UUID) args[0];
                        UUID oId = (UUID) args[1];
                        if (resourceId.equals(rId) && orgId.equals(oId)) {
                            CloudResource r = new CloudResource();
                            r.setId(resourceId);
                            r.setCloudConnectionId(connectionId);
                            r.setResourceType("EBS_VOLUME");
                            r.setLifecycleStatus("ACTIVE");
                            return Optional.of(r);
                        }
                        return Optional.empty();
                    }
                    if ("findAllByCloudConnectionId".equals(method.getName())) {
                        UUID cId = (UUID) args[0];
                        if (connectionId.equals(cId)) {
                            CloudResource r = new CloudResource();
                            r.setId(resourceId);
                            r.setCloudConnectionId(connectionId);
                            r.setResourceType("EBS_VOLUME");
                            r.setLifecycleStatus("ACTIVE");
                            return List.of(r);
                        }
                        return List.of();
                    }
                    throw new UnsupportedOperationException(method.getName());
                }
        );

        OrganizationAuthorizationService authService = new OrganizationAuthorizationService() {
            @Override
            public OrganizationContext requireMembership(UUID uId, UUID oId) {
                return new OrganizationContext(uId, oId, currentRole);
            }

            @Override
            public OrganizationContext requireRole(UUID uId, UUID oId, OrganizationRole minRole) {
                if (currentRole == OrganizationRole.MEMBER && minRole != OrganizationRole.MEMBER) {
                    throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Insufficient organization permissions");
                }
                return new OrganizationContext(uId, oId, currentRole);
            }

            @Override
            public OrganizationContext resolveAndAuthorize(UUID uId, UUID oId, OrganizationRole minRole) {
                return requireRole(uId, oId, minRole);
            }
        };

        service = new CloudFindingsServiceImpl(findingRepo, connRepo, resRepo, authService);
    }

    @Test
    void getFindingsAndDetails_supportMemberReadAndEnforceTenantOwnership() {
        currentRole = OrganizationRole.MEMBER;
        PagedResponse<CloudFindingResponse> page = service.getFindings(
                userId, orgId, connectionId, resourceId, "medium", "open", "cost_observation",
                null, 0, 20, "lastDetectedAt", "desc");

        assertEquals(1, page.content().size());
        assertEquals(findingId, page.content().get(0).id());
        assertEquals(CloudFindingSeverity.MEDIUM, page.content().get(0).severity());

        CloudFindingResponse detail = service.getFindingDetails(userId, orgId, findingId);
        assertEquals("EBS_POTENTIALLY_UNATTACHED", detail.ruleId());

        ResponseStatusException foreignConnEx = assertThrows(
                ResponseStatusException.class,
                () -> service.getFindings(userId, orgId, UUID.randomUUID(), null,
                        null, null, null, null, 0, 20, "lastDetectedAt", "desc")
        );
        assertEquals(HttpStatus.NOT_FOUND, foreignConnEx.getStatusCode());

        assertThrows(
                ResourceNotFoundException.class,
                () -> service.getFindingDetails(userId, orgId, UUID.randomUUID())
        );
    }

    @Test
    void updateFindingStatus_enforcesRbacAndValidatesTransitions() {
        currentRole = OrganizationRole.MEMBER;
        ResponseStatusException forbiddenEx = assertThrows(
                ResponseStatusException.class,
                () -> service.updateFindingStatus(userId, orgId, findingId, "ACKNOWLEDGED")
        );
        assertEquals(HttpStatus.FORBIDDEN, forbiddenEx.getStatusCode());

        currentRole = OrganizationRole.ADMIN;
        CloudFindingResponse acked = service.updateFindingStatus(userId, orgId, findingId, "ACKNOWLEDGED");
        assertEquals(CloudFindingStatus.ACKNOWLEDGED, acked.status());
        assertNull(acked.resolvedAt());

        CloudFindingResponse resolved = service.updateFindingStatus(userId, orgId, findingId, "RESOLVED");
        assertEquals(CloudFindingStatus.RESOLVED, resolved.status());
        assertNotNull(resolved.resolvedAt());

        ResponseStatusException invalidTransition = assertThrows(
                ResponseStatusException.class,
                () -> service.updateFindingStatus(userId, orgId, findingId, "ACKNOWLEDGED")
        );
        assertEquals(HttpStatus.BAD_REQUEST, invalidTransition.getStatusCode());

        CloudFindingResponse reopened = service.updateFindingStatus(userId, orgId, findingId, "OPEN");
        assertEquals(CloudFindingStatus.OPEN, reopened.status());
        assertNull(reopened.resolvedAt());
    }

    @Test
    void getFindingsSummary_returnsCountsByStatusAndSeverity() {
        CloudFindingSummaryResponse summary = service.getFindingsSummary(userId, orgId, connectionId);
        assertEquals(3L, summary.totalFindings());
        assertEquals(2L, summary.countsByStatus().get("OPEN"));
        assertEquals(0L, summary.countsByStatus().get("ACKNOWLEDGED"));
        assertEquals(1L, summary.countsByStatus().get("RESOLVED"));
        assertEquals(2L, summary.countsBySeverity().get("MEDIUM"));
        assertEquals(1L, summary.countsBySeverity().get("INFO"));
        assertEquals(0L, summary.countsBySeverity().get("CRITICAL"));
    }

    @Test
    void getFindingRemediation_enforcesMembershipCrossTenantNotFoundAndIsReadOnly() {
        currentRole = OrganizationRole.MEMBER;
        RemediationRecommendationResponse remediation =
                service.getFindingRemediation(userId, orgId, findingId);

        assertEquals(findingId, remediation.findingId());
        assertEquals("EBS_POTENTIALLY_UNATTACHED", remediation.ruleId());
        assertEquals(RemediationPriority.MEDIUM, remediation.priority());
        assertEquals(RemediationSafetyLevel.HIGH_IMPACT, remediation.safetyLevel());
        assertEquals(false, remediation.executionSupported());
        assertEquals(CloudFindingStatus.OPEN, storedFinding.getStatus());

        // Cross-tenant or missing finding returns 404 ResourceNotFoundException
        UUID otherOrgId = UUID.randomUUID();
        assertThrows(
                ResourceNotFoundException.class,
                () -> service.getFindingRemediation(userId, otherOrgId, findingId)
        );
        assertThrows(
                ResourceNotFoundException.class,
                () -> service.getFindingRemediation(userId, orgId, UUID.randomUUID())
        );
    }

    @Test
    void getFindingRemediationPlan_enforcesMembershipCrossTenantNotFoundAndIsReadOnly() {
        currentRole = OrganizationRole.MEMBER;
        RemediationPlanResponse plan =
                service.getFindingRemediationPlan(userId, orgId, findingId);

        assertNotNull(plan.planId());
        assertEquals(findingId, plan.findingId());
        assertEquals("EBS_POTENTIALLY_UNATTACHED", plan.ruleId());
        assertEquals(RemediationPriority.MEDIUM, plan.priority());
        assertEquals(RemediationSafetyLevel.HIGH_IMPACT, plan.safetyLevel());
        assertEquals(false, plan.executionSupported());
        assertEquals(CloudFindingStatus.OPEN, storedFinding.getStatus());
        assertEquals(4, plan.steps().size());

        UUID otherOrgId = UUID.randomUUID();
        assertThrows(
                ResourceNotFoundException.class,
                () -> service.getFindingRemediationPlan(userId, otherOrgId, findingId)
        );
        assertThrows(
                ResourceNotFoundException.class,
                () -> service.getFindingRemediationPlan(userId, orgId, UUID.randomUUID())
        );
    }

    @Test
    void getFindingRemediationImpact_enforcesMembershipCrossTenantNotFoundAndIsReadOnly() {
        currentRole = OrganizationRole.MEMBER;
        RemediationImpactResponse impact =
                service.getFindingRemediationImpact(userId, orgId, findingId, 2);

        assertEquals(findingId, impact.findingId());
        assertEquals("EBS_POTENTIALLY_UNATTACHED", impact.ruleId());
        assertEquals(resourceId, impact.targetResourceId());
        assertEquals(ImpactLevel.LOW, impact.impactScope());
        assertEquals(AnalysisCompleteness.COMPLETE, impact.completeness());
        assertEquals(false, impact.executionSupported());
        assertEquals(CloudFindingStatus.OPEN, storedFinding.getStatus());

        UUID otherOrgId = UUID.randomUUID();
        assertThrows(
                ResourceNotFoundException.class,
                () -> service.getFindingRemediationImpact(userId, otherOrgId, findingId, 2)
        );
        assertThrows(
                ResourceNotFoundException.class,
                () -> service.getFindingRemediationImpact(userId, orgId, UUID.randomUUID(), 2)
        );
    }
}
