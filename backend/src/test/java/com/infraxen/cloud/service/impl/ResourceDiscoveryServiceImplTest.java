package com.infraxen.cloud.service.impl;

import com.infraxen.cloud.config.DiscoveryBootstrapStsClientFactory;
import com.infraxen.cloud.config.DiscoveryBootstrapStsClientFactory.DiscoveryCredentialException;
import com.infraxen.cloud.entity.CloudConnection;
import com.infraxen.cloud.entity.CloudResource;
import com.infraxen.cloud.service.impl.CloudSyncPersistenceService.SyncStartResult;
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
import org.springframework.dao.DataRetrievalFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import software.amazon.awssdk.awscore.exception.AwsErrorDetails;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.sts.StsClient;
import software.amazon.awssdk.services.sts.model.AssumeRoleRequest;
import software.amazon.awssdk.services.sts.model.AssumeRoleResponse;
import software.amazon.awssdk.services.sts.model.Credentials;
import software.amazon.awssdk.services.sts.model.StsException;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class ResourceDiscoveryServiceImplTest {

    @Mock
    private CloudSyncPersistenceService cloudSyncPersistenceService;

    @Mock
    private OrganizationAuthorizationService authorizationService;

    @Mock
    private AwsEc2DiscoveryAdapter awsEc2DiscoveryAdapter;

    @Mock
    private AwsS3DiscoveryAdapter awsS3DiscoveryAdapter;

    @Mock
    private DiscoveryBootstrapStsClientFactory discoveryStsClientFactory;

    @InjectMocks
    private ResourceDiscoveryServiceImpl discoveryService;

    private UUID userId;
    private UUID orgId;
    private UUID connectionId;
    private UUID syncRunId;
    private CloudConnection activeConnection;

    @BeforeEach
    void setUp() {
        userId = UUID.randomUUID();
        orgId = UUID.randomUUID();
        connectionId = UUID.randomUUID();
        syncRunId = UUID.randomUUID();

        activeConnection = new CloudConnection();
        activeConnection.setId(connectionId);
        activeConnection.setOrganizationId(orgId);
        activeConnection.setRoleArn("arn:aws:iam::123456789012:role/InfraXenReadOnly");
        activeConnection.setExternalId("ext-id-secret");
        activeConnection.setRegion("ap-south-1");
        activeConnection.setStatus("ACTIVE");
    }

    @Test
    void discoverResources_success_marksInProgressThenSavesAndMarksSuccess() {
        when(authorizationService.requireRole(userId, orgId, OrganizationRole.ADMIN))
                .thenReturn(new OrganizationContext(userId, orgId, OrganizationRole.ADMIN));
        when(cloudSyncPersistenceService.claimQueuedOrStartSync(null, connectionId, orgId, userId))
                .thenReturn(new SyncStartResult(activeConnection, syncRunId));

        CloudResource ec2 = buildResource("EC2_INSTANCE", "i-123");
        CloudResource vpc = buildResource("VPC", "vpc-123");
        CloudResource ebs = buildResource("EBS_VOLUME", "vol-123");
        CloudResource subnet = buildResource("SUBNET", "subnet-123");
        CloudResource sg = buildResource("SECURITY_GROUP", "sg-123");
        CloudResource eni = buildResource("NETWORK_INTERFACE", "eni-123");
        CloudResource rt = buildResource("ROUTE_TABLE", "rtb-123");
        CloudResource igw = buildResource("INTERNET_GATEWAY", "igw-123");
        CloudResource nat = buildResource("NAT_GATEWAY", "nat-123");
        CloudResource s3 = buildResource("S3_BUCKET", "infraxen-logs");

        when(awsEc2DiscoveryAdapter.discoverInstances(eq(activeConnection), any())).thenReturn(List.of(ec2));
        when(awsEc2DiscoveryAdapter.discoverVpcs(eq(activeConnection), any())).thenReturn(List.of(vpc));
        when(awsEc2DiscoveryAdapter.discoverVolumes(eq(activeConnection), any())).thenReturn(List.of(ebs));
        when(awsEc2DiscoveryAdapter.discoverSubnets(eq(activeConnection), any())).thenReturn(List.of(subnet));
        when(awsEc2DiscoveryAdapter.discoverSecurityGroups(eq(activeConnection), any())).thenReturn(List.of(sg));
        when(awsEc2DiscoveryAdapter.discoverNetworkInterfaces(eq(activeConnection), any())).thenReturn(List.of(eni));
        when(awsEc2DiscoveryAdapter.discoverRouteTables(eq(activeConnection), any())).thenReturn(List.of(rt));
        when(awsEc2DiscoveryAdapter.discoverInternetGateways(eq(activeConnection), any())).thenReturn(List.of(igw));
        when(awsEc2DiscoveryAdapter.discoverNatGateways(eq(activeConnection), any())).thenReturn(List.of(nat));
        when(awsS3DiscoveryAdapter.discoverBuckets(eq(activeConnection), any())).thenReturn(List.of(s3));
        when(cloudSyncPersistenceService.saveDiscoveredResourcesAndMarkSuccess(
                eq(connectionId), eq(orgId), eq(syncRunId), argThat(list -> list.size() == 10)))
                .thenReturn(List.of(ec2, vpc, ebs, subnet, sg, eni, rt, igw, nat, s3));

        StsClient stsClient = mockStsSuccess();
        List<CloudResource> results =
                discoveryService.discoverResources(userId, orgId, connectionId);

        assertEquals(10, results.size());
        verify(discoveryStsClientFactory).createDiscoveryStsClient(Region.AP_SOUTH_1);
        ArgumentCaptor<AssumeRoleRequest> reqCaptor = ArgumentCaptor.forClass(AssumeRoleRequest.class);
        verify(stsClient).assumeRole(reqCaptor.capture());
        assertEquals("arn:aws:iam::123456789012:role/InfraXenReadOnly", reqCaptor.getValue().roleArn());
        assertEquals("ext-id-secret", reqCaptor.getValue().externalId());
        verify(cloudSyncPersistenceService).claimQueuedOrStartSync(null, connectionId, orgId, userId);
        verify(cloudSyncPersistenceService).saveDiscoveredResourcesAndMarkSuccess(
                eq(connectionId), eq(orgId), eq(syncRunId), any());
        verify(cloudSyncPersistenceService, never()).markSyncFailed(any(), any(), any(), any());
    }

    @Test
    void discoverResourcesForJob_alreadyCompleted_skipsExecutionIdempotently() {
        when(authorizationService.requireRole(userId, orgId, OrganizationRole.ADMIN))
                .thenReturn(new OrganizationContext(userId, orgId, OrganizationRole.ADMIN));
        when(cloudSyncPersistenceService.claimQueuedOrStartSync(syncRunId, connectionId, orgId, userId))
                .thenReturn(new SyncStartResult(null, syncRunId, true));

        List<CloudResource> results =
                discoveryService.discoverResourcesForJob(syncRunId, userId, orgId, connectionId);

        assertTrue(results.isEmpty());
        verifyNoInteractions(awsEc2DiscoveryAdapter, awsS3DiscoveryAdapter);
        verify(cloudSyncPersistenceService, never()).saveDiscoveredResourcesAndMarkSuccess(any(), any(), any(), any());
        verify(cloudSyncPersistenceService, never()).markSyncFailed(any(), any(), any(), any());
    }

    @Test
    void discoverResourcesForJob_transient5xxFailure_doesNotPersistTerminalFailedStatus() {
        when(authorizationService.requireRole(userId, orgId, OrganizationRole.ADMIN))
                .thenReturn(new OrganizationContext(userId, orgId, OrganizationRole.ADMIN));
        when(cloudSyncPersistenceService.claimQueuedOrStartSync(syncRunId, connectionId, orgId, userId))
                .thenReturn(new SyncStartResult(activeConnection, syncRunId));

        when(awsEc2DiscoveryAdapter.discoverInstances(eq(activeConnection), any()))
                .thenThrow(new IllegalStateException("Transient AWS timeout"));

        mockStsSuccess();
        ResponseStatusException ex = assertThrows(
                ResponseStatusException.class,
                () -> discoveryService.discoverResourcesForJob(syncRunId, userId, orgId, connectionId)
        );

        assertEquals(HttpStatus.BAD_GATEWAY, ex.getStatusCode());
        verify(cloudSyncPersistenceService, never()).markSyncFailed(any(), any(), any(), any());
        verify(cloudSyncPersistenceService, never())
                .saveDiscoveredResourcesAndMarkSuccess(any(), any(), any(), any());
    }

    @Test
    void discoverResourcesForJob_nonRetryable4xxFailure_marksSyncFailedImmediately() {
        when(authorizationService.requireRole(userId, orgId, OrganizationRole.ADMIN))
                .thenReturn(new OrganizationContext(userId, orgId, OrganizationRole.ADMIN));
        when(cloudSyncPersistenceService.claimQueuedOrStartSync(syncRunId, connectionId, orgId, userId))
                .thenReturn(new SyncStartResult(activeConnection, syncRunId));

        when(awsEc2DiscoveryAdapter.discoverInstances(eq(activeConnection), any()))
                .thenThrow(new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid AWS configuration"));

        mockStsSuccess();
        ResponseStatusException ex = assertThrows(
                ResponseStatusException.class,
                () -> discoveryService.discoverResourcesForJob(syncRunId, userId, orgId, connectionId)
        );

        assertEquals(HttpStatus.BAD_REQUEST, ex.getStatusCode());
        verify(cloudSyncPersistenceService).markSyncFailed(
                connectionId, orgId, syncRunId, "Invalid AWS configuration");
    }

    @Test
    void discoverResources_stsFailure_marksSyncFailedWithSanitizedMessage() {
        when(authorizationService.requireRole(userId, orgId, OrganizationRole.ADMIN))
                .thenReturn(new OrganizationContext(userId, orgId, OrganizationRole.ADMIN));
        when(cloudSyncPersistenceService.claimQueuedOrStartSync(null, connectionId, orgId, userId))
                .thenReturn(new SyncStartResult(activeConnection, syncRunId));

        StsClient stsClient = mock(StsClient.class);
        when(discoveryStsClientFactory.createDiscoveryStsClient(Region.AP_SOUTH_1)).thenReturn(stsClient);
        when(stsClient.assumeRole(any(AssumeRoleRequest.class)))
                .thenThrow(StsException.builder()
                        .message("User: arn:aws:iam::123456789012:user/secret is not authorized")
                        .awsErrorDetails(AwsErrorDetails.builder().errorCode("AccessDenied").build())
                        .build());

        ResponseStatusException ex = assertThrows(
                ResponseStatusException.class,
                () -> discoveryService.discoverResources(userId, orgId, connectionId)
        );

        assertEquals(HttpStatus.BAD_GATEWAY, ex.getStatusCode());
        assertEquals("AWS STS role assumption failed (AccessDenied)", ex.getReason());
        assertFalse(ex.getReason().contains("123456789012"));
        verify(cloudSyncPersistenceService).markSyncFailed(
                connectionId, orgId, syncRunId, "AWS STS role assumption failed (AccessDenied)");
        verify(cloudSyncPersistenceService, never())
                .saveDiscoveredResourcesAndMarkSuccess(any(), any(), any(), any());
    }

    @Test
    void discoverResources_missingDiscoveryCredentials_marksSyncFailedWithSanitizedError() {
        when(authorizationService.requireRole(userId, orgId, OrganizationRole.ADMIN))
                .thenReturn(new OrganizationContext(userId, orgId, OrganizationRole.ADMIN));
        when(cloudSyncPersistenceService.claimQueuedOrStartSync(null, connectionId, orgId, userId))
                .thenReturn(new SyncStartResult(activeConnection, syncRunId));
        when(discoveryStsClientFactory.createDiscoveryStsClient(Region.AP_SOUTH_1))
                .thenThrow(new DiscoveryCredentialException(
                        "DISCOVERY_CREDENTIALS_MISSING",
                        "Explicit AWS discovery credentials are not configured"
                ));

        ResponseStatusException ex = assertThrows(
                ResponseStatusException.class,
                () -> discoveryService.discoverResources(userId, orgId, connectionId)
        );

        assertEquals(HttpStatus.BAD_GATEWAY, ex.getStatusCode());
        assertEquals("AWS discovery credentials error (DISCOVERY_CREDENTIALS_MISSING)", ex.getReason());
        verifyNoInteractions(awsEc2DiscoveryAdapter, awsS3DiscoveryAdapter);
        verify(cloudSyncPersistenceService).markSyncFailed(
                connectionId, orgId, syncRunId, "AWS discovery credentials error (DISCOVERY_CREDENTIALS_MISSING)");
    }

    @Test
    void discoverResources_adapterFailure_marksSyncFailedWithoutSavingInventory() {
        when(authorizationService.requireRole(userId, orgId, OrganizationRole.ADMIN))
                .thenReturn(new OrganizationContext(userId, orgId, OrganizationRole.ADMIN));
        when(cloudSyncPersistenceService.claimQueuedOrStartSync(null, connectionId, orgId, userId))
                .thenReturn(new SyncStartResult(activeConnection, syncRunId));

        when(awsEc2DiscoveryAdapter.discoverInstances(eq(activeConnection), any()))
                .thenReturn(List.of(buildResource("EC2_INSTANCE", "i-123")));
        when(awsEc2DiscoveryAdapter.discoverVpcs(eq(activeConnection), any()))
                .thenThrow(new IllegalStateException("Raw internal EC2 detail"));

        mockStsSuccess();
        ResponseStatusException ex = assertThrows(
                ResponseStatusException.class,
                () -> discoveryService.discoverResources(userId, orgId, connectionId)
        );

        assertEquals(HttpStatus.BAD_GATEWAY, ex.getStatusCode());
        assertEquals("Cloud resource discovery failed", ex.getReason());
        verify(cloudSyncPersistenceService).markSyncFailed(
                connectionId, orgId, syncRunId, "Cloud resource discovery failed");
        verify(cloudSyncPersistenceService, never())
                .saveDiscoveredResourcesAndMarkSuccess(any(), any(), any(), any());
    }

    @Test
    void discoverResources_persistenceFailure_marksSyncFailedWith500() {
        when(authorizationService.requireRole(userId, orgId, OrganizationRole.ADMIN))
                .thenReturn(new OrganizationContext(userId, orgId, OrganizationRole.ADMIN));
        when(cloudSyncPersistenceService.claimQueuedOrStartSync(null, connectionId, orgId, userId))
                .thenReturn(new SyncStartResult(activeConnection, syncRunId));

        when(awsEc2DiscoveryAdapter.discoverInstances(eq(activeConnection), any())).thenReturn(List.of());
        when(awsEc2DiscoveryAdapter.discoverVpcs(eq(activeConnection), any())).thenReturn(List.of());
        when(awsEc2DiscoveryAdapter.discoverVolumes(eq(activeConnection), any())).thenReturn(List.of());
        when(awsS3DiscoveryAdapter.discoverBuckets(eq(activeConnection), any())).thenReturn(List.of());
        when(cloudSyncPersistenceService.saveDiscoveredResourcesAndMarkSuccess(
                eq(connectionId), eq(orgId), eq(syncRunId), any()))
                .thenThrow(new DataRetrievalFailureException("DB constraint error"));

        mockStsSuccess();
        ResponseStatusException ex = assertThrows(
                ResponseStatusException.class,
                () -> discoveryService.discoverResources(userId, orgId, connectionId)
        );

        assertEquals(HttpStatus.INTERNAL_SERVER_ERROR, ex.getStatusCode());
        assertEquals("Failed to persist discovered cloud resources", ex.getReason());
        verify(cloudSyncPersistenceService).markSyncFailed(
                connectionId, orgId, syncRunId, "Failed to persist discovered cloud resources");
    }

    @Test
    void discoverResources_concurrentSyncConflict_propagatesConflict() {
        when(authorizationService.requireRole(userId, orgId, OrganizationRole.ADMIN))
                .thenReturn(new OrganizationContext(userId, orgId, OrganizationRole.ADMIN));
        when(cloudSyncPersistenceService.claimQueuedOrStartSync(null, connectionId, orgId, userId))
                .thenThrow(new ResponseStatusException(
                        HttpStatus.CONFLICT, "A cloud sync is already in progress for this connection"));

        ResponseStatusException ex = assertThrows(
                ResponseStatusException.class,
                () -> discoveryService.discoverResources(userId, orgId, connectionId)
        );

        assertEquals(HttpStatus.CONFLICT, ex.getStatusCode());
        verifyNoInteractions(awsEc2DiscoveryAdapter, awsS3DiscoveryAdapter);
    }

    private StsClient mockStsSuccess() {
        StsClient stsClient = mock(StsClient.class);
        when(discoveryStsClientFactory.createDiscoveryStsClient(Region.AP_SOUTH_1)).thenReturn(stsClient);

        AssumeRoleResponse response = AssumeRoleResponse.builder()
                .credentials(Credentials.builder()
                        .accessKeyId("ASIA_TEST")
                        .secretAccessKey("secret_test")
                        .sessionToken("token_test")
                        .expiration(Instant.now().plusSeconds(900))
                        .build())
                .build();
        when(stsClient.assumeRole(any(AssumeRoleRequest.class))).thenReturn(response);
        return stsClient;
    }

    private CloudResource buildResource(String type, String externalId) {
        CloudResource resource = new CloudResource();
        resource.setCloudConnectionId(connectionId);
        resource.setProvider("AWS");
        resource.setResourceType(type);
        resource.setExternalResourceId(externalId);
        resource.setResourceName(externalId);
        resource.setRegion("ap-south-1");
        resource.setStatus("ACTIVE");
        resource.setDetails(Map.of());
        return resource;
    }
}
