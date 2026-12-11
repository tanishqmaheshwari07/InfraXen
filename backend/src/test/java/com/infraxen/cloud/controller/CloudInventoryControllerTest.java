package com.infraxen.cloud.controller;

import com.infraxen.cloud.dto.AsyncCloudDiscoveryResponse;
import com.infraxen.cloud.dto.CloudResourceGraphEdgeResponse;
import com.infraxen.cloud.dto.CloudResourceGraphNodeResponse;
import com.infraxen.cloud.dto.CloudResourceGraphResponse;
import com.infraxen.cloud.dto.CloudResourceRelationshipResponse;
import com.infraxen.cloud.dto.CloudResourceResponse;
import com.infraxen.cloud.dto.PagedResponse;
import com.infraxen.cloud.service.AsyncCloudDiscoveryService;
import com.infraxen.cloud.service.CloudConnectionService;
import com.infraxen.cloud.service.CloudInventoryService;
import com.infraxen.cloud.service.ResourceDiscoveryService;
import com.infraxen.common.exception.GlobalExceptionHandler;
import com.infraxen.common.exception.ResourceNotFoundException;
import com.infraxen.user.entity.User;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.method.annotation.AuthenticationPrincipalArgumentResolver;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.server.ResponseStatusException;

import java.time.OffsetDateTime;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@ExtendWith(MockitoExtension.class)
class CloudInventoryControllerTest {

    private MockMvc mockMvc;

    @Mock
    private CloudInventoryService cloudInventoryService;

    @Mock
    private CloudConnectionService cloudConnectionService;

    @Mock
    private AsyncCloudDiscoveryService asyncCloudDiscoveryService;

    @Mock
    private ResourceDiscoveryService resourceDiscoveryService;

    private User authenticatedUser;
    private UUID orgId;
    private UUID connectionId;
    private UUID resourceId;

    @BeforeEach
    void setUp() {
        SecurityContextHolder.clearContext();
        CloudInventoryController inventoryController = new CloudInventoryController(cloudInventoryService);
        CloudConnectionController connectionController =
                new CloudConnectionController(cloudConnectionService, asyncCloudDiscoveryService);
        CloudResourceController legacyResourceController =
                new CloudResourceController(cloudInventoryService);

        mockMvc = MockMvcBuilders.standaloneSetup(
                        inventoryController,
                        connectionController,
                        legacyResourceController
                )
                .setControllerAdvice(new GlobalExceptionHandler())
                .setCustomArgumentResolvers(new AuthenticationPrincipalArgumentResolver())
                .build();

        authenticatedUser = new User();
        authenticatedUser.setId(UUID.randomUUID());
        authenticatedUser.setEmail("member@infraxen.io");
        authenticatedUser.setEnabled(true);

        orgId = UUID.randomUUID();
        connectionId = UUID.randomUUID();
        resourceId = UUID.randomUUID();
    }

    @Test
    void getOrganizationInventory_defaultPaginationAndSorting_doesNotInvokeAwsDiscovery() throws Exception {
        authenticate();

        CloudResourceResponse ec2 = sampleResponse("EC2_INSTANCE", "ap-south-1", "ACTIVE");
        PagedResponse<CloudResourceResponse> paged = new PagedResponse<>(
                List.of(ec2), 0, 20, 1, 1, true, true, false, false
        );

        when(cloudInventoryService.getOrganizationInventory(
                authenticatedUser.getId(), orgId, null, null, null, null, null, null,
                0, 20, "discoveredAt", "desc"))
                .thenReturn(paged);

        mockMvc.perform(get("/api/v1/organizations/" + orgId + "/resources"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[0].id").value(resourceId.toString()))
                .andExpect(jsonPath("$.content[0].lifecycleStatus").value("ACTIVE"))
                .andExpect(jsonPath("$.page").value(0))
                .andExpect(jsonPath("$.size").value(20))
                .andExpect(jsonPath("$.totalElements").value(1));

        verifyNoInteractions(resourceDiscoveryService);
    }

    @Test
    void getOrganizationInventory_supportsLifecycleAndStaleFiltersWithPagination() throws Exception {
        authenticate();

        CloudResourceResponse ec2 = sampleResponse("EC2_INSTANCE", "ap-south-1", "STALE");
        PagedResponse<CloudResourceResponse> paged = new PagedResponse<>(
                List.of(ec2), 1, 10, 15, 2, false, true, false, true
        );

        when(cloudInventoryService.getOrganizationInventory(
                authenticatedUser.getId(), orgId, "EC2_INSTANCE", "ap-south-1", connectionId, "AWS",
                "STALE", true, 1, 10, "resourceName", "asc"))
                .thenReturn(paged);

        mockMvc.perform(get("/api/v1/organizations/" + orgId + "/resources")
                        .param("resourceType", "EC2_INSTANCE")
                        .param("region", "ap-south-1")
                        .param("cloudConnectionId", connectionId.toString())
                        .param("provider", "AWS")
                        .param("lifecycleStatus", "STALE")
                        .param("staleOnly", "true")
                        .param("page", "1")
                        .param("size", "10")
                        .param("sortBy", "resourceName")
                        .param("direction", "asc"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[0].lifecycleStatus").value("STALE"))
                .andExpect(jsonPath("$.page").value(1))
                .andExpect(jsonPath("$.size").value(10));

        verifyNoInteractions(resourceDiscoveryService);
    }

    @Test
    void getOrganizationInventory_unauthenticated_returnsUnauthorized() throws Exception {
        mockMvc.perform(get("/api/v1/organizations/" + orgId + "/resources"))
                .andExpect(status().isUnauthorized());

        verifyNoInteractions(cloudInventoryService, resourceDiscoveryService);
    }

    @Test
    void getOrganizationInventory_nonMember_returnsForbidden() throws Exception {
        authenticate();

        when(cloudInventoryService.getOrganizationInventory(
                authenticatedUser.getId(), orgId, null, null, null, null, null, null,
                0, 20, "discoveredAt", "desc"))
                .thenThrow(new ResponseStatusException(HttpStatus.FORBIDDEN, "You do not have access to this organization"));

        mockMvc.perform(get("/api/v1/organizations/" + orgId + "/resources"))
                .andExpect(status().isForbidden());
    }

    @Test
    void getResourceDetails_valid_returnsResourceWithoutCallingAws() throws Exception {
        authenticate();

        CloudResourceResponse s3 = sampleResponse("S3_BUCKET", "us-east-1", "ACTIVE");
        when(cloudInventoryService.getResourceDetails(authenticatedUser.getId(), orgId, resourceId))
                .thenReturn(s3);

        mockMvc.perform(get("/api/v1/organizations/" + orgId + "/resources/" + resourceId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(resourceId.toString()))
                .andExpect(jsonPath("$.resourceType").value("S3_BUCKET"));

        verifyNoInteractions(resourceDiscoveryService);
    }

    @Test
    void getResourceDetails_missingOrCrossOrg_returnsNotFound() throws Exception {
        authenticate();

        when(cloudInventoryService.getResourceDetails(authenticatedUser.getId(), orgId, resourceId))
                .thenThrow(new ResourceNotFoundException("Cloud resource not found"));

        mockMvc.perform(get("/api/v1/organizations/" + orgId + "/resources/" + resourceId))
                .andExpect(status().isNotFound());
    }

    @Test
    void getResourceGraph_valid_returnsGraphWithoutCallingAws() throws Exception {
        authenticate();

        UUID ec2Id = UUID.randomUUID();
        UUID vpcId = UUID.randomUUID();
        CloudResourceGraphResponse graph = new CloudResourceGraphResponse(
                orgId,
                connectionId,
                "ACTIVE",
                2,
                1,
                false,
                Map.of("EC2_INSTANCE", 1, "VPC", 1),
                Map.of("ACTIVE", 2),
                List.of(
                        new CloudResourceGraphNodeResponse(ec2Id, connectionId, "AWS", "EC2_INSTANCE", "i-1", "web", "us-east-1", "running", "ACTIVE", Map.of("instanceType", "t3.micro")),
                        new CloudResourceGraphNodeResponse(vpcId, connectionId, "AWS", "VPC", "vpc-1", "main", "us-east-1", "available", "ACTIVE", Map.of("cidrBlock", "10.0.0.0/16"))
                ),
                List.of(
                        new CloudResourceGraphEdgeResponse(UUID.randomUUID(), connectionId, ec2Id, vpcId, "RUNS_IN_VPC", Map.of("vpcId", "vpc-1"))
                )
        );

        when(cloudInventoryService.getResourceGraph(authenticatedUser.getId(), orgId, connectionId, null, 500))
                .thenReturn(graph);

        mockMvc.perform(get("/api/v1/organizations/" + orgId + "/resources/graph")
                        .param("cloudConnectionId", connectionId.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.lifecycleFilter").value("ACTIVE"))
                .andExpect(jsonPath("$.nodeCount").value(2))
                .andExpect(jsonPath("$.edgeCount").value(1))
                .andExpect(jsonPath("$.countsByResourceType.EC2_INSTANCE").value(1))
                .andExpect(jsonPath("$.countsByLifecycleStatus.ACTIVE").value(2))
                .andExpect(jsonPath("$.nodes[0].details.instanceType").value("t3.micro"))
                .andExpect(jsonPath("$.edges[0].relationshipType").value("RUNS_IN_VPC"));

        verifyNoInteractions(resourceDiscoveryService);
    }

    @Test
    void getResourceGraph_explicitLifecycleStatus_passesFilterToService() throws Exception {
        authenticate();

        UUID deletedId = UUID.randomUUID();
        CloudResourceGraphResponse graph = new CloudResourceGraphResponse(
                orgId,
                connectionId,
                1,
                0,
                false,
                List.of(new CloudResourceGraphNodeResponse(
                        deletedId, connectionId, "AWS", "EC2_INSTANCE", "i-del", "old-box", "ap-south-1", "terminated", "DELETED"
                )),
                List.of()
        );

        when(cloudInventoryService.getResourceGraph(authenticatedUser.getId(), orgId, connectionId, "DELETED", 500))
                .thenReturn(graph);

        mockMvc.perform(get("/api/v1/organizations/" + orgId + "/resources/graph")
                        .param("cloudConnectionId", connectionId.toString())
                        .param("lifecycleStatus", "DELETED"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.nodeCount").value(1))
                .andExpect(jsonPath("$.nodes[0].lifecycleStatus").value("DELETED"));

        verifyNoInteractions(resourceDiscoveryService);
    }

    @Test
    void validateResourceGraph_validAndUnauthenticated_returnsValidationSummaryOrUnauthorized() throws Exception {
        mockMvc.perform(get("/api/v1/organizations/" + orgId + "/resources/graph/validate"))
                .andExpect(status().isUnauthorized());

        authenticate();

        var response = new com.infraxen.cloud.dto.CloudResourceGraphValidationResponse(
                orgId,
                connectionId,
                "ACTIVE",
                5,
                4,
                0,
                Map.of(),
                Map.of(),
                List.of()
        );
        when(cloudInventoryService.validateResourceGraph(authenticatedUser.getId(), orgId, connectionId, null))
                .thenReturn(response);

        mockMvc.perform(get("/api/v1/organizations/" + orgId + "/resources/graph/validate")
                        .param("cloudConnectionId", connectionId.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalNodesEvaluated").value(5))
                .andExpect(jsonPath("$.totalRelationshipsEvaluated").value(4))
                .andExpect(jsonPath("$.totalFindings").value(0));

        verifyNoInteractions(resourceDiscoveryService);
    }

    @Test
    void getResourceGraph_unauthenticated_returnsUnauthorized() throws Exception {
        mockMvc.perform(get("/api/v1/organizations/" + orgId + "/resources/graph"))
                .andExpect(status().isUnauthorized());

        verifyNoInteractions(cloudInventoryService, resourceDiscoveryService);
    }

    @Test
    void discoverResources_admin_returnsAcceptedAndQueuedResponse() throws Exception {
        authenticate();

        UUID jobId = UUID.randomUUID();
        when(asyncCloudDiscoveryService.enqueueDiscovery(authenticatedUser.getId(), orgId, connectionId))
                .thenReturn(AsyncCloudDiscoveryResponse.queued(jobId, orgId, connectionId, OffsetDateTime.now()));

        mockMvc.perform(post("/api/v1/organizations/" + orgId + "/cloud-connections/" + connectionId + "/discover"))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.jobId").value(jobId.toString()))
                .andExpect(jsonPath("$.organizationId").value(orgId.toString()))
                .andExpect(jsonPath("$.cloudConnectionId").value(connectionId.toString()))
                .andExpect(jsonPath("$.status").value("QUEUED"))
                .andExpect(jsonPath("$.message").value(AsyncCloudDiscoveryResponse.QUEUED_MESSAGE));

        verifyNoInteractions(resourceDiscoveryService);
    }

    @Test
    void discoverResources_memberOrInactiveOrUnauthenticated_returnsExpectedErrors() throws Exception {
        mockMvc.perform(post("/api/v1/organizations/" + orgId + "/cloud-connections/" + connectionId + "/discover"))
                .andExpect(status().isUnauthorized());

        authenticate();
        doThrow(new ResponseStatusException(HttpStatus.FORBIDDEN, "Insufficient organization permissions"))
                .when(asyncCloudDiscoveryService).enqueueDiscovery(authenticatedUser.getId(), orgId, connectionId);
        mockMvc.perform(post("/api/v1/organizations/" + orgId + "/cloud-connections/" + connectionId + "/discover"))
                .andExpect(status().isForbidden());

        doThrow(new ResponseStatusException(HttpStatus.BAD_REQUEST, "Cloud connection must be verified before discovery"))
                .when(asyncCloudDiscoveryService).enqueueDiscovery(authenticatedUser.getId(), orgId, connectionId);
        mockMvc.perform(post("/api/v1/organizations/" + orgId + "/cloud-connections/" + connectionId + "/discover"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void getOrganizationAndResourceRelationships_enforceAuthAndReturnPagedDtos() throws Exception {
        mockMvc.perform(get("/api/v1/organizations/" + orgId + "/resources/relationships"))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(get("/api/v1/organizations/" + orgId + "/resources/" + resourceId + "/relationships"))
                .andExpect(status().isUnauthorized());

        authenticate();
        UUID targetId = UUID.randomUUID();
        OffsetDateTime now = OffsetDateTime.now();
        CloudResourceRelationshipResponse dto = new CloudResourceRelationshipResponse(
                UUID.randomUUID(),
                orgId,
                connectionId,
                resourceId,
                targetId,
                "RUNS_IN_VPC",
                Map.of("vpcId", "vpc-001"),
                now,
                now
        );
        PagedResponse<CloudResourceRelationshipResponse> paged = new PagedResponse<>(
                List.of(dto), 0, 20, 1, 1, true, true, false, false
        );

        when(cloudInventoryService.getOrganizationRelationships(
                authenticatedUser.getId(), orgId, connectionId, "RUNS_IN_VPC", null, null, 0, 20, "createdAt", "desc"))
                .thenReturn(paged);

        mockMvc.perform(get("/api/v1/organizations/" + orgId + "/resources/relationships")
                        .param("cloudConnectionId", connectionId.toString())
                        .param("relationshipType", "RUNS_IN_VPC"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[0].relationshipType").value("RUNS_IN_VPC"))
                .andExpect(jsonPath("$.content[0].sourceResourceId").value(resourceId.toString()))
                .andExpect(jsonPath("$.totalElements").value(1));

        when(cloudInventoryService.getResourceRelationships(
                authenticatedUser.getId(), orgId, resourceId, null, "OUTGOING", 0, 20, "createdAt", "desc"))
                .thenReturn(paged);

        mockMvc.perform(get("/api/v1/organizations/" + orgId + "/resources/" + resourceId + "/relationships")
                        .param("edgeDirection", "OUTGOING"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[0].targetResourceId").value(targetId.toString()));

        when(cloudInventoryService.getResourceRelationships(
                authenticatedUser.getId(), orgId, resourceId, null, "ALL", 0, 20, "createdAt", "desc"))
                .thenThrow(new ResourceNotFoundException("Cloud resource not found"));

        mockMvc.perform(get("/api/v1/organizations/" + orgId + "/resources/" + resourceId + "/relationships"))
                .andExpect(status().isNotFound());
    }

    private void authenticate() {
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(authenticatedUser, null, Collections.emptyList())
        );
    }

    private CloudResourceResponse sampleResponse(String resourceType, String region, String lifecycleStatus) {
        OffsetDateTime now = OffsetDateTime.now();
        return new CloudResourceResponse(
                resourceId,
                connectionId,
                "AWS",
                resourceType,
                "ext-123",
                "sample-name",
                region,
                "ACTIVE",
                lifecycleStatus,
                Map.of("region", region),
                now,
                now,
                now,
                now,
                now
        );
    }
}
