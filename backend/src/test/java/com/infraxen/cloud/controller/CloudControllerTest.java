package com.infraxen.cloud.controller;

import com.infraxen.cloud.dto.CloudConnectionResponse;
import com.infraxen.cloud.dto.CloudConnectionSetupResponse;
import com.infraxen.cloud.dto.CloudConnectionSyncStatusResponse;
import com.infraxen.cloud.dto.CloudResourceResponse;
import com.infraxen.cloud.dto.CloudSyncHistoryResponse;
import com.infraxen.cloud.dto.CreateCloudConnectionRequest;
import com.infraxen.cloud.dto.PagedResponse;
import com.infraxen.cloud.service.AsyncCloudDiscoveryService;
import com.infraxen.cloud.service.CloudConnectionService;
import com.infraxen.cloud.service.CloudInventoryService;
import com.infraxen.common.exception.GlobalExceptionHandler;
import com.infraxen.user.entity.User;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.method.annotation.AuthenticationPrincipalArgumentResolver;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.time.OffsetDateTime;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@ExtendWith(MockitoExtension.class)
class CloudControllerTest {

    private MockMvc mockMvc;

    @Mock
    private CloudConnectionService cloudConnectionService;

    @Mock
    private AsyncCloudDiscoveryService asyncCloudDiscoveryService;

    @Mock
    private CloudInventoryService cloudInventoryService;

    private User authenticatedUser;
    private UUID orgId;
    private UUID connectionId;

    @BeforeEach
    void setUp() {
        SecurityContextHolder.clearContext();
        CloudConnectionController connectionController =
                new CloudConnectionController(cloudConnectionService, asyncCloudDiscoveryService);
        CloudResourceController resourceController = new CloudResourceController(cloudInventoryService);

        mockMvc = MockMvcBuilders.standaloneSetup(connectionController, resourceController)
                .setControllerAdvice(new GlobalExceptionHandler())
                .setCustomArgumentResolvers(new AuthenticationPrincipalArgumentResolver())
                .build();

        authenticatedUser = new User();
        authenticatedUser.setId(UUID.randomUUID());
        authenticatedUser.setEmail("admin@infraxen.io");
        authenticatedUser.setEnabled(true);

        orgId = UUID.randomUUID();
        connectionId = UUID.randomUUID();
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void createConnection_invalidRoleArnAndRegion_returnsBadRequest() throws Exception {
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(authenticatedUser, null, Collections.emptyList())
        );

        mockMvc.perform(post("/api/v1/organizations/" + orgId + "/cloud-connections")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"connectionName\":\"Bad\",\"roleArn\":\"not-an-arn\",\"region\":\"invalid\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.validationErrors.roleArn").exists())
                .andExpect(jsonPath("$.validationErrors.region").exists());

        verifyNoInteractions(cloudConnectionService);
    }

    @Test
    void createConnection_valid_returnsCreated() throws Exception {
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(authenticatedUser, null, Collections.emptyList())
        );

        when(cloudConnectionService.createConnection(eq(authenticatedUser.getId()), eq(orgId), any(CreateCloudConnectionRequest.class)))
                .thenReturn(new CloudConnectionSetupResponse(
                        connectionId,
                        "AWS",
                        "Prod AWS",
                        "arn:aws:iam::123456789012:role/InfraXenReadOnly",
                        "ap-south-1",
                        null,
                        "PENDING",
                        null,
                        OffsetDateTime.now(),
                        "secure-external-id"
                ));

        mockMvc.perform(post("/api/v1/organizations/" + orgId + "/cloud-connections")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"connectionName\":\"Prod AWS\",\"roleArn\":\"arn:aws:iam::123456789012:role/InfraXenReadOnly\",\"region\":\"ap-south-1\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("PENDING"))
                .andExpect(jsonPath("$.externalId").value("secure-external-id"));
    }

    @Test
    void getConnections_authenticated_doesNotExposeExternalId() throws Exception {
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(authenticatedUser, null, Collections.emptyList())
        );

        when(cloudConnectionService.getConnections(authenticatedUser.getId(), orgId))
                .thenReturn(List.of(new CloudConnectionResponse(
                        connectionId,
                        "AWS",
                        "Prod AWS",
                        "arn:aws:iam::123456789012:role/InfraXenReadOnly",
                        "ap-south-1",
                        null,
                        "PENDING",
                        null,
                        OffsetDateTime.now()
                )));

        mockMvc.perform(get("/api/v1/organizations/" + orgId + "/cloud-connections"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].connectionName").value("Prod AWS"))
                .andExpect(jsonPath("$[0].externalId").doesNotExist());
    }

    @Test
    void verifyConnection_authenticated_doesNotExposeExternalId() throws Exception {
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(authenticatedUser, null, Collections.emptyList())
        );

        when(cloudConnectionService.verifyConnection(authenticatedUser.getId(), orgId, connectionId))
                .thenReturn(new CloudConnectionResponse(
                        connectionId,
                        "AWS",
                        "Prod AWS",
                        "arn:aws:iam::123456789012:role/InfraXenReadOnly",
                        "ap-south-1",
                        "123456789012",
                        "ACTIVE",
                        OffsetDateTime.now(),
                        OffsetDateTime.now()
                ));

        mockMvc.perform(post("/api/v1/organizations/" + orgId + "/cloud-connections/" + connectionId + "/verify"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ACTIVE"))
                .andExpect(jsonPath("$.externalId").doesNotExist());
    }

    @Test
    void getResources_authenticated_returnsPersistedPagedInventoryWithDeprecationHeader() throws Exception {
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(authenticatedUser, null, Collections.emptyList())
        );

        OffsetDateTime now = OffsetDateTime.now();
        CloudResourceResponse s3 = new CloudResourceResponse(
                UUID.randomUUID(),
                connectionId,
                "AWS",
                "S3_BUCKET",
                "infraxen-assets",
                "infraxen-assets",
                "us-east-1",
                "ACTIVE",
                "ACTIVE",
                Map.of("bucketRegion", "us-east-1"),
                now,
                now,
                now,
                now,
                now
        );

        PagedResponse<CloudResourceResponse> page = new PagedResponse<>(
                List.of(s3), 0, 20, 1L, 1, true, true, false, false
        );

        when(cloudInventoryService.getConnectionInventory(
                authenticatedUser.getId(),
                orgId,
                connectionId,
                null,
                null,
                null,
                null,
                null,
                0,
                20,
                "discoveredAt",
                "desc"
        )).thenReturn(page);

        mockMvc.perform(get("/api/organizations/" + orgId + "/cloud-connections/" + connectionId + "/resources"))
                .andExpect(status().isOk())
                .andExpect(header().string("Deprecation", "true"))
                .andExpect(jsonPath("$.content[0].resourceType").value("S3_BUCKET"))
                .andExpect(jsonPath("$.content[0].region").value("us-east-1"))
                .andExpect(jsonPath("$.totalElements").value(1));
    }

    @Test
    void getResources_emptyInventory_returnsEmptyPagedResponse() throws Exception {
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(authenticatedUser, null, Collections.emptyList())
        );

        PagedResponse<CloudResourceResponse> empty = new PagedResponse<>(
                List.of(), 0, 20, 0L, 0, true, true, false, false
        );

        when(cloudInventoryService.getConnectionInventory(
                authenticatedUser.getId(),
                orgId,
                connectionId,
                null,
                null,
                null,
                null,
                null,
                0,
                20,
                "discoveredAt",
                "desc"
        )).thenReturn(empty);

        mockMvc.perform(get("/api/organizations/" + orgId + "/cloud-connections/" + connectionId + "/resources"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content").isEmpty())
                .andExpect(jsonPath("$.totalElements").value(0));
    }

    @Test
    void getResources_unauthenticated_returnsUnauthorized() throws Exception {
        mockMvc.perform(get("/api/organizations/" + orgId + "/cloud-connections/" + connectionId + "/resources"))
                .andExpect(status().isUnauthorized());

        verifyNoInteractions(cloudInventoryService);
    }

    @Test
    void getSyncStatus_authenticatedMember_returnsStatusWithoutSecrets() throws Exception {
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(authenticatedUser, null, Collections.emptyList())
        );

        when(cloudConnectionService.getSyncStatus(authenticatedUser.getId(), orgId, connectionId))
                .thenReturn(new CloudConnectionSyncStatusResponse(
                        connectionId,
                        "SUCCESS",
                        OffsetDateTime.now().minusSeconds(5),
                        OffsetDateTime.now(),
                        null
                ));

        mockMvc.perform(get("/api/v1/organizations/" + orgId + "/cloud-connections/" + connectionId + "/sync-status"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.cloudConnectionId").value(connectionId.toString()))
                .andExpect(jsonPath("$.syncStatus").value("SUCCESS"))
                .andExpect(jsonPath("$.roleArn").doesNotExist())
                .andExpect(jsonPath("$.externalId").doesNotExist());
    }

    @Test
    void getSyncStatus_unauthenticated_returnsUnauthorized() throws Exception {
        mockMvc.perform(get("/api/v1/organizations/" + orgId + "/cloud-connections/" + connectionId + "/sync-status"))
                .andExpect(status().isUnauthorized());

        verifyNoInteractions(cloudConnectionService);
    }

    @Test
    void getSyncHistory_authenticatedMember_returnsPagedHistory() throws Exception {
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(authenticatedUser, null, Collections.emptyList())
        );

        UUID syncRunId = UUID.randomUUID();
        CloudSyncHistoryResponse item = new CloudSyncHistoryResponse(
                syncRunId,
                connectionId,
                orgId,
                authenticatedUser.getId(),
                OffsetDateTime.now().minusSeconds(10),
                OffsetDateTime.now(),
                "SUCCESS",
                4,
                2,
                2,
                1,
                null
        );
        PagedResponse<CloudSyncHistoryResponse> paged = new PagedResponse<>(
                List.of(item), 0, 20, 1, 1, true, true, false, false
        );

        when(cloudConnectionService.getSyncHistory(
                authenticatedUser.getId(), orgId, connectionId, 0, 20, "startedAt", "desc"))
                .thenReturn(paged);

        mockMvc.perform(get("/api/v1/organizations/" + orgId + "/cloud-connections/" + connectionId + "/sync-history"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[0].syncRunId").value(syncRunId.toString()))
                .andExpect(jsonPath("$.content[0].syncStatus").value("SUCCESS"))
                .andExpect(jsonPath("$.content[0].roleArn").doesNotExist())
                .andExpect(jsonPath("$.content[0].externalId").doesNotExist());
    }

    @Test
    void getSyncRunDetails_authenticatedMember_returnsDetails() throws Exception {
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(authenticatedUser, null, Collections.emptyList())
        );

        UUID syncRunId = UUID.randomUUID();
        CloudSyncHistoryResponse item = new CloudSyncHistoryResponse(
                syncRunId,
                connectionId,
                orgId,
                authenticatedUser.getId(),
                OffsetDateTime.now().minusSeconds(10),
                OffsetDateTime.now(),
                "FAILED",
                0,
                0,
                0,
                0,
                "AWS STS role assumption failed (AccessDenied)"
        );

        when(cloudConnectionService.getSyncRunDetails(
                authenticatedUser.getId(), orgId, connectionId, syncRunId))
                .thenReturn(item);

        mockMvc.perform(get("/api/v1/organizations/" + orgId + "/cloud-connections/" + connectionId + "/sync-history/" + syncRunId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.syncRunId").value(syncRunId.toString()))
                .andExpect(jsonPath("$.syncStatus").value("FAILED"))
                .andExpect(jsonPath("$.errorSummary").value("AWS STS role assumption failed (AccessDenied)"));
    }
}
