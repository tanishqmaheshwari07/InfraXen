package com.infraxen.cloud.service.impl;

import com.infraxen.cloud.dto.CloudRiskScoreResponse;
import com.infraxen.cloud.entity.CloudConnection;
import com.infraxen.cloud.entity.CloudFinding;
import com.infraxen.cloud.entity.CloudFindingSeverity;
import com.infraxen.cloud.entity.CloudFindingStatus;
import com.infraxen.cloud.repository.CloudConnectionRepository;
import com.infraxen.cloud.repository.CloudFindingRepository;
import com.infraxen.cloud.risk.RiskLevel;
import com.infraxen.cloud.risk.RiskScoringPolicy;
import com.infraxen.organization.entity.OrganizationRole;
import com.infraxen.organization.security.OrganizationContext;
import com.infraxen.organization.service.OrganizationAuthorizationService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.lang.reflect.Proxy;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class CloudRiskScoringServiceImplTest {

    private UUID userId;
    private UUID orgId;
    private UUID connAId;
    private UUID connBId;
    private UUID foreignConnId;
    private boolean denyMembership;
    private CloudRiskScoringServiceImpl service;

    @BeforeEach
    void setUp() {
        userId = UUID.randomUUID();
        orgId = UUID.randomUUID();
        connAId = UUID.randomUUID();
        connBId = UUID.randomUUID();
        foreignConnId = UUID.randomUUID();
        denyMembership = false;

        CloudConnection connA = new CloudConnection();
        connA.setId(connAId);
        connA.setOrganizationId(orgId);
        connA.setConnectionName("AWS Prod");

        CloudConnection connB = new CloudConnection();
        connB.setId(connBId);
        connB.setOrganizationId(orgId);
        connB.setConnectionName("AWS Staging");

        CloudFinding findingA = new CloudFinding();
        findingA.setId(UUID.randomUUID());
        findingA.setOrganizationId(orgId);
        findingA.setCloudConnectionId(connAId);
        findingA.setResourceId(UUID.randomUUID());
        findingA.setRuleId("EBS_POTENTIALLY_UNATTACHED");
        findingA.setFindingType("COST_OBSERVATION");
        findingA.setSeverity(CloudFindingSeverity.MEDIUM);
        findingA.setStatus(CloudFindingStatus.OPEN);
        findingA.setTitle("Unattached EBS A");

        CloudFinding findingB = new CloudFinding();
        findingB.setId(UUID.randomUUID());
        findingB.setOrganizationId(orgId);
        findingB.setCloudConnectionId(connBId);
        findingB.setResourceId(UUID.randomUUID());
        findingB.setRuleId("RESOURCE_MISSING_VPC_RELATIONSHIP");
        findingB.setFindingType("TOPOLOGY_GAP");
        findingB.setSeverity(CloudFindingSeverity.LOW);
        findingB.setStatus(CloudFindingStatus.ACKNOWLEDGED);
        findingB.setTitle("Missing VPC B");

        OrganizationAuthorizationService authService = (OrganizationAuthorizationService) Proxy.newProxyInstance(
                OrganizationAuthorizationService.class.getClassLoader(),
                new Class<?>[]{OrganizationAuthorizationService.class},
                (proxy, method, args) -> {
                    if (denyMembership) {
                        throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Not a member");
                    }
                    return new OrganizationContext(userId, orgId, OrganizationRole.MEMBER);
                }
        );

        CloudConnectionRepository connRepo = (CloudConnectionRepository) Proxy.newProxyInstance(
                CloudConnectionRepository.class.getClassLoader(),
                new Class<?>[]{CloudConnectionRepository.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "findAllByOrganizationId" -> List.of(connA, connB);
                    case "findByIdAndOrganizationId" -> {
                        UUID id = (UUID) args[0];
                        UUID oId = (UUID) args[1];
                        if (connAId.equals(id) && orgId.equals(oId)) {
                            yield Optional.of(connA);
                        }
                        yield Optional.empty();
                    }
                    default -> throw new UnsupportedOperationException(method.getName());
                }
        );

        CloudFindingRepository findingRepo = (CloudFindingRepository) Proxy.newProxyInstance(
                CloudFindingRepository.class.getClassLoader(),
                new Class<?>[]{CloudFindingRepository.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "findAllByOrganizationIdAndStatusIn" -> List.of(findingA, findingB);
                    case "findAllByOrganizationIdAndCloudConnectionIdAndStatusIn" -> List.of(findingA);
                    case "countByOrganizationIdAndStatus" -> 4L;
                    case "countByOrganizationIdAndCloudConnectionIdAndStatus" -> 1L;
                    default -> throw new UnsupportedOperationException(method.getName());
                }
        );

        service = new CloudRiskScoringServiceImpl(
                authService,
                connRepo,
                findingRepo,
                new RiskScoringPolicy()
        );
    }

    @Test
    void getRiskScore_orgWide_aggregatesAcrossConnections() {
        CloudRiskScoreResponse response = service.getRiskScore(userId, orgId, null);

        assertEquals(orgId, response.organizationId());
        assertNull(response.cloudConnectionId());
        assertEquals(2L, response.activeFindingCount());
        assertEquals(1L, response.openFindingCount());
        assertEquals(1L, response.acknowledgedFindingCount());
        assertEquals(4L, response.resolvedFindingCount());
        assertEquals(17.5, response.totalWeightedPoints());
        assertEquals(26, response.score());
        assertEquals(RiskLevel.MODERATE, response.riskLevel());
        assertEquals(2, response.connectionBreakdown().size());
    }

    @Test
    void getRiskScore_singleConnection_scopesToConnection() {
        CloudRiskScoreResponse response = service.getRiskScore(userId, orgId, connAId);

        assertEquals(connAId, response.cloudConnectionId());
        assertEquals(1L, response.activeFindingCount());
        assertEquals(1L, response.resolvedFindingCount());
        assertEquals(15.0, response.totalWeightedPoints());
        assertEquals(23, response.score());
        assertEquals(1, response.connectionBreakdown().size());
        assertEquals("AWS Prod", response.connectionBreakdown().get(0).connectionName());
    }

    @Test
    void getRiskScore_foreignConnectionId_throwsNotFound() {
        ResponseStatusException ex = assertThrows(
                ResponseStatusException.class,
                () -> service.getRiskScore(userId, orgId, foreignConnId)
        );
        assertEquals(HttpStatus.NOT_FOUND, ex.getStatusCode());
    }

    @Test
    void getRiskScore_nonMember_throwsForbidden() {
        denyMembership = true;
        ResponseStatusException ex = assertThrows(
                ResponseStatusException.class,
                () -> service.getRiskScore(userId, orgId, null)
        );
        assertEquals(HttpStatus.FORBIDDEN, ex.getStatusCode());
    }
}
