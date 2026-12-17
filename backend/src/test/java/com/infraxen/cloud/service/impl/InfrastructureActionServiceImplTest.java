package com.infraxen.cloud.service.impl;

import com.infraxen.cloud.actions.InfrastructureActionDryRunEngine;
import com.infraxen.cloud.actions.InfrastructureActionRegistry;
import com.infraxen.cloud.actions.InfrastructureActionStatus;
import com.infraxen.cloud.dto.InfrastructureActionDryRunRequest;
import com.infraxen.cloud.dto.InfrastructureActionPlanResponse;
import com.infraxen.cloud.entity.CloudConnection;
import com.infraxen.cloud.entity.CloudResource;
import com.infraxen.cloud.entity.CloudResourceRelationship;
import com.infraxen.cloud.repository.CloudConnectionRepository;
import com.infraxen.cloud.repository.CloudResourceRelationshipRepository;
import com.infraxen.cloud.repository.CloudResourceRepository;
import com.infraxen.common.exception.ResourceNotFoundException;
import com.infraxen.organization.service.OrganizationAuthorizationService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

class InfrastructureActionServiceImplTest {

    private OrganizationAuthorizationService authorizationService;
    private CloudConnectionRepository cloudConnectionRepository;
    private CloudResourceRepository cloudResourceRepository;
    private CloudResourceRelationshipRepository relationshipRepository;
    private InfrastructureActionServiceImpl service;

    private final UUID userId = UUID.randomUUID();
    private final UUID orgId = UUID.randomUUID();
    private final UUID connId = UUID.randomUUID();
    private final UUID resourceId = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        authorizationService = mock(OrganizationAuthorizationService.class);
        cloudConnectionRepository = mock(CloudConnectionRepository.class);
        cloudResourceRepository = mock(CloudResourceRepository.class);
        relationshipRepository = mock(CloudResourceRelationshipRepository.class);

        service = new InfrastructureActionServiceImpl(
                authorizationService,
                cloudConnectionRepository,
                cloudResourceRepository,
                relationshipRepository,
                new InfrastructureActionRegistry(),
                new InfrastructureActionDryRunEngine()
        );
    }

    @Test
    void dryRunAction_validRequestEnforcesMembershipAndPerformsReadOnlyLookup() {
        CloudConnection conn = new CloudConnection();
        conn.setId(connId);
        conn.setOrganizationId(orgId);
        conn.setSyncStatus("SUCCESS");
        conn.setLastSuccessfulSyncAt(java.time.OffsetDateTime.now().minusMinutes(5));

        CloudResource ec2 = new CloudResource();
        ec2.setId(resourceId);
        ec2.setCloudConnectionId(connId);
        ec2.setResourceType("EC2_INSTANCE");
        ec2.setExternalResourceId("i-0abc");
        ec2.setResourceName("api-01");
        ec2.setRegion("ap-south-1");
        ec2.setLifecycleStatus("ACTIVE");
        ec2.setDetails(Map.of("state", "running"));

        CloudResourceRelationship rel = new CloudResourceRelationship();
        rel.setSourceResourceId(resourceId);
        rel.setTargetResourceId(UUID.randomUUID());

        when(cloudConnectionRepository.findByIdAndOrganizationId(connId, orgId)).thenReturn(Optional.of(conn));
        when(cloudResourceRepository.findByIdAndCloudConnectionId(resourceId, connId)).thenReturn(Optional.of(ec2));
        when(relationshipRepository.findAllByOrganizationIdAndCloudConnectionId(orgId, connId))
                .thenReturn(List.of(rel));

        InfrastructureActionPlanResponse response = service.dryRunAction(
                userId, orgId, connId,
                new InfrastructureActionDryRunRequest("STOP_EC2_INSTANCE", resourceId, "Plan check", Map.of())
        );

        assertEquals(InfrastructureActionStatus.VALIDATED_DRY_RUN, response.status());
        assertTrue(response.dryRun());
        assertFalse(response.executionSupported());
        verify(authorizationService).requireMembership(userId, orgId);
        verify(cloudConnectionRepository).findByIdAndOrganizationId(connId, orgId);
        verify(cloudResourceRepository).findByIdAndCloudConnectionId(resourceId, connId);
        verify(cloudResourceRepository).findAllByCloudConnectionId(connId);
        verifyNoMoreInteractions(cloudConnectionRepository, cloudResourceRepository);
    }

    @Test
    void dryRunAction_enforcesCrossTenantAndMembershipBoundariesAndRejectsUnsupportedActions() {
        UUID otherOrgId = UUID.randomUUID();
        doThrow(new ResponseStatusException(org.springframework.http.HttpStatus.FORBIDDEN, "Not a member"))
                .when(authorizationService).requireMembership(userId, otherOrgId);

        assertThrows(ResponseStatusException.class, () -> service.dryRunAction(
                userId, otherOrgId, connId,
                new InfrastructureActionDryRunRequest("STOP_EC2_INSTANCE", resourceId, null, Map.of())
        ));
        verifyNoInteractions(cloudConnectionRepository, cloudResourceRepository);

        assertThrows(ResponseStatusException.class, () -> service.dryRunAction(
                userId, orgId, connId,
                new InfrastructureActionDryRunRequest("TERMINATE_EC2_INSTANCE", resourceId, null, Map.of())
        ));

        when(cloudConnectionRepository.findByIdAndOrganizationId(connId, orgId)).thenReturn(Optional.empty());
        assertThrows(ResourceNotFoundException.class, () -> service.dryRunAction(
                userId, orgId, connId,
                new InfrastructureActionDryRunRequest("STOP_EC2_INSTANCE", resourceId, null, Map.of())
        ));

        CloudConnection conn = new CloudConnection();
        conn.setId(connId);
        conn.setOrganizationId(orgId);
        conn.setSyncStatus("SUCCESS");
        conn.setLastSuccessfulSyncAt(java.time.OffsetDateTime.now().minusMinutes(5));
        when(cloudConnectionRepository.findByIdAndOrganizationId(connId, orgId)).thenReturn(Optional.of(conn));
        when(cloudResourceRepository.findByIdAndCloudConnectionId(resourceId, connId)).thenReturn(Optional.empty());

        assertThrows(ResourceNotFoundException.class, () -> service.dryRunAction(
                userId, orgId, connId,
                new InfrastructureActionDryRunRequest("STOP_EC2_INSTANCE", resourceId, null, Map.of())
        ));
    }
}
