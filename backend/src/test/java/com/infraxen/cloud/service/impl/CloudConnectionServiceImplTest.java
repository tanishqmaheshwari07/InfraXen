package com.infraxen.cloud.service.impl;

import com.infraxen.cloud.dto.CloudConnectionResponse;
import com.infraxen.cloud.dto.CloudConnectionSetupResponse;
import com.infraxen.cloud.dto.CloudConnectionSyncStatusResponse;
import com.infraxen.cloud.dto.CloudSyncHistoryResponse;
import com.infraxen.cloud.dto.CreateCloudConnectionRequest;
import com.infraxen.cloud.dto.PagedResponse;
import com.infraxen.cloud.entity.CloudConnection;
import com.infraxen.cloud.entity.CloudSyncHistory;
import com.infraxen.cloud.repository.CloudConnectionRepository;
import com.infraxen.cloud.repository.CloudSyncHistoryRepository;
import com.infraxen.cloud.security.ExternalIdGenerator;
import com.infraxen.cloud.service.AwsRoleVerificationService;
import com.infraxen.organization.entity.OrganizationRole;
import com.infraxen.organization.security.OrganizationContext;
import com.infraxen.organization.service.OrganizationAuthorizationService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class CloudConnectionServiceImplTest {

    @Mock
    private CloudConnectionRepository cloudConnectionRepository;

    @Mock
    private CloudSyncHistoryRepository cloudSyncHistoryRepository;

    @Mock
    private OrganizationAuthorizationService authorizationService;

    @Mock
    private ExternalIdGenerator externalIdGenerator;

    @Mock
    private AwsRoleVerificationService awsRoleVerificationService;

    @InjectMocks
    private CloudConnectionServiceImpl cloudConnectionService;

    private UUID userId;
    private UUID orgId;

    @BeforeEach
    void setUp() {
        userId = UUID.randomUUID();
        orgId = UUID.randomUUID();
    }

    @Test
    void createConnection_validRequest_generatesExternalIdAndPersistsPending() {
        CreateCloudConnectionRequest request = new CreateCloudConnectionRequest(
                "Prod AWS",
                "arn:aws:iam::123456789012:role/InfraXenReadOnly",
                "ap-south-1"
        );

        when(authorizationService.requireRole(userId, orgId, OrganizationRole.ADMIN))
                .thenReturn(new OrganizationContext(userId, orgId, OrganizationRole.ADMIN));
        when(cloudConnectionRepository.existsByOrganizationIdAndRoleArn(orgId, request.roleArn()))
                .thenReturn(false);
        when(externalIdGenerator.generate()).thenReturn("secure-random-external-id");
        when(cloudConnectionRepository.save(any(CloudConnection.class)))
                .thenAnswer(invocation -> {
                    CloudConnection conn = invocation.getArgument(0);
                    conn.setId(UUID.randomUUID());
                    return conn;
                });

        CloudConnectionSetupResponse response =
                cloudConnectionService.createConnection(userId, orgId, request);

        assertEquals("AWS", response.provider());
        assertEquals("Prod AWS", response.connectionName());
        assertEquals("PENDING", response.status());
        assertEquals("secure-random-external-id", response.externalId());

        ArgumentCaptor<CloudConnection> captor = ArgumentCaptor.forClass(CloudConnection.class);
        verify(cloudConnectionRepository).save(captor.capture());
        assertEquals("secure-random-external-id", captor.getValue().getExternalId());
        assertEquals(orgId, captor.getValue().getOrganizationId());
    }

    @Test
    void createConnection_duplicateRoleArn_throwsConflict() {
        CreateCloudConnectionRequest request = new CreateCloudConnectionRequest(
                "Prod AWS",
                "arn:aws:iam::123456789012:role/InfraXenReadOnly",
                "ap-south-1"
        );

        when(authorizationService.requireRole(userId, orgId, OrganizationRole.ADMIN))
                .thenReturn(new OrganizationContext(userId, orgId, OrganizationRole.ADMIN));
        when(cloudConnectionRepository.existsByOrganizationIdAndRoleArn(orgId, request.roleArn()))
                .thenReturn(true);

        ResponseStatusException ex = assertThrows(
                ResponseStatusException.class,
                () -> cloudConnectionService.createConnection(userId, orgId, request)
        );

        assertEquals(HttpStatus.CONFLICT, ex.getStatusCode());
        verify(cloudConnectionRepository, never()).save(any());
    }

    @Test
    void createConnection_nonAdmin_throwsForbidden() {
        CreateCloudConnectionRequest request = new CreateCloudConnectionRequest(
                "Prod AWS",
                "arn:aws:iam::123456789012:role/InfraXenReadOnly",
                "ap-south-1"
        );

        when(authorizationService.requireRole(userId, orgId, OrganizationRole.ADMIN))
                .thenThrow(new ResponseStatusException(HttpStatus.FORBIDDEN, "Insufficient organization permissions"));

        ResponseStatusException ex = assertThrows(
                ResponseStatusException.class,
                () -> cloudConnectionService.createConnection(userId, orgId, request)
        );

        assertEquals(HttpStatus.FORBIDDEN, ex.getStatusCode());
        verifyNoInteractions(cloudConnectionRepository);
    }

    @Test
    void getConnections_member_returnsOrgScopedConnections() {
        CloudConnection conn = new CloudConnection();
        conn.setId(UUID.randomUUID());
        conn.setOrganizationId(orgId);
        conn.setConnectionName("Staging AWS");
        conn.setRoleArn("arn:aws:iam::123456789012:role/Staging");
        conn.setRegion("us-east-1");
        conn.setStatus("ACTIVE");

        when(authorizationService.requireMembership(userId, orgId))
                .thenReturn(new OrganizationContext(userId, orgId, OrganizationRole.MEMBER));
        when(cloudConnectionRepository.findAllByOrganizationId(orgId))
                .thenReturn(List.of(conn));

        List<CloudConnectionResponse> responses = cloudConnectionService.getConnections(userId, orgId);

        assertEquals(1, responses.size());
        assertEquals("Staging AWS", responses.get(0).connectionName());
        verify(authorizationService).requireMembership(userId, orgId);
        verify(cloudConnectionRepository, never()).findAll();
    }

    @Test
    void getConnections_nonMember_throwsForbidden() {
        when(authorizationService.requireMembership(userId, orgId))
                .thenThrow(new ResponseStatusException(
                        HttpStatus.FORBIDDEN,
                        "You do not have access to this organization"
                ));

        ResponseStatusException ex = assertThrows(
                ResponseStatusException.class,
                () -> cloudConnectionService.getConnections(userId, orgId)
        );

        assertEquals(HttpStatus.FORBIDDEN, ex.getStatusCode());
        verifyNoInteractions(cloudConnectionRepository);
    }

    @Test
    void verifyConnection_matchingAccountId_setsActive() {
        UUID connectionId = UUID.randomUUID();
        CloudConnection conn = new CloudConnection();
        conn.setId(connectionId);
        conn.setOrganizationId(orgId);
        conn.setRoleArn("arn:aws:iam::123456789012:role/InfraXenReadOnly");
        conn.setStatus("PENDING");

        when(authorizationService.requireRole(userId, orgId, OrganizationRole.ADMIN))
                .thenReturn(new OrganizationContext(userId, orgId, OrganizationRole.ADMIN));
        when(cloudConnectionRepository.findByIdAndOrganizationId(connectionId, orgId))
                .thenReturn(Optional.of(conn));
        when(awsRoleVerificationService.verifyRoleAndGetAccountId(conn))
                .thenReturn("123456789012");
        when(cloudConnectionRepository.save(any(CloudConnection.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        CloudConnectionResponse response =
                cloudConnectionService.verifyConnection(userId, orgId, connectionId);

        assertEquals("ACTIVE", response.status());
        assertEquals("123456789012", response.accountId());
        assertNotNull(response.lastVerifiedAt());
    }

    @Test
    void verifyConnection_accountIdMismatch_setsErrorAndThrowsBadGateway() {
        UUID connectionId = UUID.randomUUID();
        CloudConnection conn = new CloudConnection();
        conn.setId(connectionId);
        conn.setOrganizationId(orgId);
        conn.setRoleArn("arn:aws:iam::123456789012:role/InfraXenReadOnly");
        conn.setStatus("PENDING");

        when(authorizationService.requireRole(userId, orgId, OrganizationRole.ADMIN))
                .thenReturn(new OrganizationContext(userId, orgId, OrganizationRole.ADMIN));
        when(cloudConnectionRepository.findByIdAndOrganizationId(connectionId, orgId))
                .thenReturn(Optional.of(conn));
        when(awsRoleVerificationService.verifyRoleAndGetAccountId(conn))
                .thenReturn("999999999999");

        ResponseStatusException ex = assertThrows(
                ResponseStatusException.class,
                () -> cloudConnectionService.verifyConnection(userId, orgId, connectionId)
        );

        assertEquals(HttpStatus.BAD_GATEWAY, ex.getStatusCode());
        assertEquals("ERROR", conn.getStatus());
        verify(cloudConnectionRepository).save(conn);
    }

    @Test
    void verifyConnection_stsFailure_setsErrorAndThrowsBadGateway() {
        UUID connectionId = UUID.randomUUID();
        CloudConnection conn = new CloudConnection();
        conn.setId(connectionId);
        conn.setOrganizationId(orgId);
        conn.setRoleArn("arn:aws:iam::123456789012:role/InfraXenReadOnly");
        conn.setStatus("PENDING");

        when(authorizationService.requireRole(userId, orgId, OrganizationRole.ADMIN))
                .thenReturn(new OrganizationContext(userId, orgId, OrganizationRole.ADMIN));
        when(cloudConnectionRepository.findByIdAndOrganizationId(connectionId, orgId))
                .thenReturn(Optional.of(conn));
        when(awsRoleVerificationService.verifyRoleAndGetAccountId(conn))
                .thenThrow(new IllegalStateException("AWS role verification failed"));

        ResponseStatusException ex = assertThrows(
                ResponseStatusException.class,
                () -> cloudConnectionService.verifyConnection(userId, orgId, connectionId)
        );

        assertEquals(HttpStatus.BAD_GATEWAY, ex.getStatusCode());
        assertEquals("ERROR", conn.getStatus());
        verify(cloudConnectionRepository).save(conn);
    }

    @Test
    void getSyncStatus_validMember_returnsSanitizedStatus() {
        UUID connectionId = UUID.randomUUID();
        CloudConnection conn = new CloudConnection();
        conn.setId(connectionId);
        conn.setOrganizationId(orgId);
        conn.setRoleArn("arn:aws:iam::123456789012:role/SecretRole");
        conn.setExternalId("secret-external-id");
        conn.setSyncStatus("SUCCESS");
        conn.setSyncError(null);

        when(authorizationService.requireMembership(userId, orgId))
                .thenReturn(new OrganizationContext(userId, orgId, OrganizationRole.MEMBER));
        when(cloudConnectionRepository.findByIdAndOrganizationId(connectionId, orgId))
                .thenReturn(Optional.of(conn));

        CloudConnectionSyncStatusResponse response =
                cloudConnectionService.getSyncStatus(userId, orgId, connectionId);

        assertEquals(connectionId, response.cloudConnectionId());
        assertEquals("SUCCESS", response.syncStatus());
        assertNull(response.syncError());
    }

    @Test
    void getSyncStatus_crossTenantDenied_throwsForbidden() {
        UUID connectionId = UUID.randomUUID();
        when(authorizationService.requireMembership(userId, orgId))
                .thenThrow(new ResponseStatusException(HttpStatus.FORBIDDEN, "You do not have access to this organization"));

        ResponseStatusException ex = assertThrows(
                ResponseStatusException.class,
                () -> cloudConnectionService.getSyncStatus(userId, orgId, connectionId)
        );

        assertEquals(HttpStatus.FORBIDDEN, ex.getStatusCode());
        verifyNoInteractions(cloudConnectionRepository);
    }

    @Test
    void getSyncHistory_validMember_returnsPagedHistory() {
        UUID connectionId = UUID.randomUUID();
        CloudConnection conn = new CloudConnection();
        conn.setId(connectionId);
        conn.setOrganizationId(orgId);

        CloudSyncHistory history = new CloudSyncHistory();
        history.setId(UUID.randomUUID());
        history.setCloudConnectionId(connectionId);
        history.setOrganizationId(orgId);
        history.setSyncStatus("SUCCESS");
        history.setDiscoveredCount(5);
        history.setCreatedCount(2);
        history.setUpdatedCount(3);
        history.setStaleCount(1);

        var pageable = org.springframework.data.domain.PageRequest.of(
                0, 20, org.springframework.data.domain.Sort.by(
                        org.springframework.data.domain.Sort.Direction.DESC, "startedAt"));
        var page = new org.springframework.data.domain.PageImpl<>(List.of(history), pageable, 1);

        when(authorizationService.requireMembership(userId, orgId))
                .thenReturn(new OrganizationContext(userId, orgId, OrganizationRole.MEMBER));
        when(cloudConnectionRepository.findByIdAndOrganizationId(connectionId, orgId))
                .thenReturn(Optional.of(conn));
        when(cloudSyncHistoryRepository.findAllByCloudConnectionIdAndOrganizationId(
                eq(connectionId), eq(orgId), any(org.springframework.data.domain.Pageable.class)))
                .thenReturn(page);

        PagedResponse<CloudSyncHistoryResponse> response = cloudConnectionService.getSyncHistory(
                userId, orgId, connectionId, 0, 20, "startedAt", "desc");

        assertEquals(1, response.content().size());
        assertEquals("SUCCESS", response.content().get(0).syncStatus());
        assertEquals(5, response.content().get(0).discoveredCount());
        assertEquals(1, response.content().get(0).staleCount());
    }

    @Test
    void getSyncRunDetails_missingRun_throwsNotFound() {
        UUID connectionId = UUID.randomUUID();
        UUID syncRunId = UUID.randomUUID();
        CloudConnection conn = new CloudConnection();
        conn.setId(connectionId);
        conn.setOrganizationId(orgId);

        when(authorizationService.requireMembership(userId, orgId))
                .thenReturn(new OrganizationContext(userId, orgId, OrganizationRole.MEMBER));
        when(cloudConnectionRepository.findByIdAndOrganizationId(connectionId, orgId))
                .thenReturn(Optional.of(conn));
        when(cloudSyncHistoryRepository.findByIdAndCloudConnectionIdAndOrganizationId(syncRunId, connectionId, orgId))
                .thenReturn(Optional.empty());

        ResponseStatusException ex = assertThrows(
                ResponseStatusException.class,
                () -> cloudConnectionService.getSyncRunDetails(userId, orgId, connectionId, syncRunId)
        );

        assertEquals(HttpStatus.NOT_FOUND, ex.getStatusCode());
    }

    @Test
    void getSyncHistory_invalidPaginationAndSort_throwsBadRequest() {
        UUID connectionId = UUID.randomUUID();
        CloudConnection conn = new CloudConnection();
        conn.setId(connectionId);
        conn.setOrganizationId(orgId);

        when(authorizationService.requireMembership(userId, orgId))
                .thenReturn(new OrganizationContext(userId, orgId, OrganizationRole.MEMBER));
        when(cloudConnectionRepository.findByIdAndOrganizationId(connectionId, orgId))
                .thenReturn(Optional.of(conn));

        assertThrows(ResponseStatusException.class, () ->
                cloudConnectionService.getSyncHistory(userId, orgId, connectionId, -1, 20, "startedAt", "desc"));
        assertThrows(ResponseStatusException.class, () ->
                cloudConnectionService.getSyncHistory(userId, orgId, connectionId, 0, 0, "startedAt", "desc"));
        assertThrows(ResponseStatusException.class, () ->
                cloudConnectionService.getSyncHistory(userId, orgId, connectionId, 0, 101, "startedAt", "desc"));
        assertThrows(ResponseStatusException.class, () ->
                cloudConnectionService.getSyncHistory(userId, orgId, connectionId, 0, 20, "invalidField", "desc"));
        assertThrows(ResponseStatusException.class, () ->
                cloudConnectionService.getSyncHistory(userId, orgId, connectionId, 0, 20, "startedAt", "sideways"));

        verifyNoInteractions(cloudSyncHistoryRepository);
    }
}
