package com.infraxen.cloud.messaging;

import com.infraxen.cloud.entity.CloudConnection;
import com.infraxen.cloud.entity.CloudResource;
import com.infraxen.cloud.entity.CloudSyncHistory;
import com.infraxen.cloud.repository.CloudConnectionRepository;
import com.infraxen.cloud.repository.CloudSyncHistoryRepository;
import com.infraxen.cloud.service.impl.AwsEc2DiscoveryAdapter;
import com.infraxen.cloud.service.impl.AwsS3DiscoveryAdapter;
import com.infraxen.cloud.service.impl.CloudSyncPersistenceService;
import com.infraxen.cloud.service.impl.ResourceDiscoveryServiceImpl;
import com.infraxen.cloud.service.impl.ResourceDiscoveryTestSupport;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageBuilder;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.rabbit.core.RabbitAdmin;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.web.server.ResponseStatusException;

import software.amazon.awssdk.auth.credentials.AwsSessionCredentials;
import software.amazon.awssdk.core.exception.SdkClientException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class AsyncCloudDiscoveryIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private RabbitTemplate rabbitTemplate;

    @Autowired
    private RabbitAdmin rabbitAdmin;

    @Autowired
    private CloudConnectionRepository cloudConnectionRepository;

    @Autowired
    private CloudSyncHistoryRepository cloudSyncHistoryRepository;

    @Autowired
    private CloudSyncPersistenceService cloudSyncPersistenceService;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @MockitoSpyBean
    private ResourceDiscoveryServiceImpl resourceDiscoveryService;

    @MockitoBean
    private AwsEc2DiscoveryAdapter awsEc2DiscoveryAdapter;

    @MockitoBean
    private AwsS3DiscoveryAdapter awsS3DiscoveryAdapter;

    private final List<UUID> createdConnectionIds = new ArrayList<>();
    private final List<UUID> createdOrganizationIds = new ArrayList<>();
    private final List<UUID> createdUserIds = new ArrayList<>();

    @BeforeEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
        drainQueue(CloudDiscoveryRabbitConfig.DISCOVERY_QUEUE);
        drainQueue(CloudDiscoveryRabbitConfig.DISCOVERY_DLQ);
    }

    @AfterEach
    void cleanupTestRecords() {
        drainQueue(CloudDiscoveryRabbitConfig.DISCOVERY_DLQ);

        for (UUID connectionId : createdConnectionIds) {
            jdbcTemplate.update("DELETE FROM cloud_resource_relationships WHERE cloud_connection_id = ?", connectionId);
            jdbcTemplate.update("DELETE FROM cloud_resources WHERE cloud_connection_id = ?", connectionId);
            jdbcTemplate.update("DELETE FROM cloud_sync_history WHERE cloud_connection_id = ?", connectionId);
            jdbcTemplate.update("DELETE FROM cloud_connections WHERE id = ?", connectionId);
        }
        for (UUID orgId : createdOrganizationIds) {
            jdbcTemplate.update("DELETE FROM organization_memberships WHERE organization_id = ?", orgId);
            jdbcTemplate.update("DELETE FROM organizations WHERE id = ?", orgId);
        }
        for (UUID userId : createdUserIds) {
            jdbcTemplate.update("DELETE FROM refresh_tokens WHERE user_id = ?", userId);
            jdbcTemplate.update("DELETE FROM users WHERE id = ?", userId);
        }

        createdConnectionIds.clear();
        createdOrganizationIds.clear();
        createdUserIds.clear();
    }

    @Test
    void asyncDiscoveryEndToEndSuccessFailureIdempotencyAndRbac() throws Exception {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        String ownerToken = registerAndLogin("Owner " + suffix, "owner-" + suffix + "@infraxen.test", "StrongPass#2026");
        UUID orgId = createOrganization(ownerToken, "Async Test Org " + suffix);
        UUID connectionId = createActiveCloudConnection(ownerToken, orgId, "Primary AWS " + suffix, suffix);

        AwsSessionCredentials fakeCreds = AwsSessionCredentials.create("AKIA_TEST", "SECRET_TEST", "TOKEN_TEST");
        ResourceDiscoveryTestSupport.assumeCustomerRole(
                doReturn(fakeCreds).when(resourceDiscoveryService),
                any(CloudConnection.class));

        CloudResource ec2WithVpc = mockResource(connectionId, "AWS", "EC2_INSTANCE", "i-async-01", "web-node", "us-east-1", "running");
        ec2WithVpc.setDetails(Map.of(
                "vpcId", "vpc-async-01",
                "subnetId", "subnet-async-01",
                "securityGroupIds", List.of("sg-async-01", "sg-async-02")
        ));
        CloudResource vpcRes = mockResource(connectionId, "AWS", "VPC", "vpc-async-01", "main-vpc", "us-east-1", "available");
        CloudResource ebsAttached = mockResource(connectionId, "AWS", "EBS_VOLUME", "vol-async-01", "root-vol", "us-east-1", "in-use");
        ebsAttached.setDetails(Map.of("attachedInstanceIds", List.of("i-async-01")));
        CloudResource subnetRes = mockResource(connectionId, "AWS", "SUBNET", "subnet-async-01", "public-a", "us-east-1", "available");
        subnetRes.setDetails(Map.of("vpcId", "vpc-async-01"));
        CloudResource sg1Res = mockResource(connectionId, "AWS", "SECURITY_GROUP", "sg-async-01", "web-sg", "us-east-1", "ACTIVE");
        CloudResource sg2Res = mockResource(connectionId, "AWS", "SECURITY_GROUP", "sg-async-02", "app-sg", "us-east-1", "ACTIVE");
        CloudResource eniRes = mockResource(connectionId, "AWS", "NETWORK_INTERFACE", "eni-async-01", "primary-eni", "us-east-1", "in-use");
        eniRes.setDetails(Map.of(
                "vpcId", "vpc-async-01",
                "subnetId", "subnet-async-01",
                "attachedInstanceId", "i-async-01",
                "securityGroupIds", List.of("sg-async-01")
        ));
        CloudResource rtbRes = mockResource(connectionId, "AWS", "ROUTE_TABLE", "rtb-async-01", "main-rtb", "us-east-1", "ACTIVE");
        rtbRes.setDetails(Map.of(
                "vpcId", "vpc-async-01",
                "associatedSubnetIds", List.of("subnet-async-01"),
                "routes", List.of(
                        Map.of("destinationCidrBlock", "0.0.0.0/0", "gatewayId", "igw-async-01", "state", "active"),
                        Map.of("destinationCidrBlock", "10.1.0.0/16", "natGatewayId", "nat-async-01", "state", "active")
                )
        ));
        CloudResource igwRes = mockResource(connectionId, "AWS", "INTERNET_GATEWAY", "igw-async-01", "main-igw", "us-east-1", "attached");
        igwRes.setDetails(Map.of("attachedVpcIds", List.of("vpc-async-01")));
        CloudResource natRes = mockResource(connectionId, "AWS", "NAT_GATEWAY", "nat-async-01", "main-nat", "us-east-1", "available");
        natRes.setDetails(Map.of(
                "vpcId", "vpc-async-01",
                "subnetId", "subnet-async-01"
        ));

        when(awsEc2DiscoveryAdapter.discoverInstances(any(), any()))
                .thenReturn(List.of(ec2WithVpc));
        when(awsEc2DiscoveryAdapter.discoverVpcs(any(), any()))
                .thenReturn(List.of(vpcRes));
        when(awsEc2DiscoveryAdapter.discoverVolumes(any(), any()))
                .thenReturn(List.of(ebsAttached));
        when(awsEc2DiscoveryAdapter.discoverSubnets(any(), any()))
                .thenReturn(List.of(subnetRes));
        when(awsEc2DiscoveryAdapter.discoverSecurityGroups(any(), any()))
                .thenReturn(List.of(sg1Res, sg2Res));
        when(awsEc2DiscoveryAdapter.discoverNetworkInterfaces(any(), any()))
                .thenReturn(List.of(eniRes));
        when(awsEc2DiscoveryAdapter.discoverRouteTables(any(), any()))
                .thenReturn(List.of(rtbRes));
        when(awsEc2DiscoveryAdapter.discoverInternetGateways(any(), any()))
                .thenReturn(List.of(igwRes));
        when(awsEc2DiscoveryAdapter.discoverNatGateways(any(), any()))
                .thenReturn(List.of(natRes));
        when(awsS3DiscoveryAdapter.discoverBuckets(any(), any()))
                .thenReturn(List.of(mockResource(connectionId, "AWS", "S3_BUCKET", "bucket-async-" + suffix, "bucket-async-" + suffix, "us-east-1", "ACTIVE")));

        // 1. Happy path: POST /discover -> 202 QUEUED -> worker -> SUCCESS + 11 resources
        MvcResult discoverResult = mockMvc.perform(post("/api/v1/organizations/{orgId}/cloud-connections/{connId}/discover", orgId, connectionId)
                        .header("Authorization", "Bearer " + ownerToken))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.status").value("QUEUED"))
                .andExpect(jsonPath("$.organizationId").value(orgId.toString()))
                .andExpect(jsonPath("$.cloudConnectionId").value(connectionId.toString()))
                .andReturn();

        JsonNode discoverJson = objectMapper.readTree(discoverResult.getResponse().getContentAsString());
        UUID jobId1 = UUID.fromString(discoverJson.get("jobId").asText());

        JsonNode run1 = pollSyncRunUntilTerminal(ownerToken, orgId, connectionId, jobId1, Duration.ofSeconds(10));
        assertThat(run1.get("syncStatus").asText()).isEqualTo("SUCCESS");
        assertThat(run1.get("discoveredCount").asInt()).isEqualTo(11);
        assertThat(run1.get("createdCount").asInt()).isEqualTo(11);
        assertThat(run1.get("errorSummary").isNull()).isTrue();

        mockMvc.perform(get("/api/v1/organizations/{orgId}/cloud-connections/{connId}/sync-status", orgId, connectionId)
                        .header("Authorization", "Bearer " + ownerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.syncStatus").value("SUCCESS"))
                .andExpect(jsonPath("$.syncError").isEmpty());

        mockMvc.perform(get("/api/v1/organizations/{orgId}/resources", orgId)
                        .param("cloudConnectionId", connectionId.toString())
                        .header("Authorization", "Bearer " + ownerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(11))
                .andExpect(jsonPath("$.content[0].lifecycleStatus").value("ACTIVE"));

        mockMvc.perform(get("/api/v1/organizations/{orgId}/resources", orgId)
                        .param("cloudConnectionId", connectionId.toString())
                        .param("resourceType", "SUBNET")
                        .header("Authorization", "Bearer " + ownerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(1));

        mockMvc.perform(get("/api/v1/organizations/{orgId}/resources", orgId)
                        .param("cloudConnectionId", connectionId.toString())
                        .param("resourceType", "SECURITY_GROUP")
                        .header("Authorization", "Bearer " + ownerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(2));

        for (String networkType : List.of("NETWORK_INTERFACE", "ROUTE_TABLE", "INTERNET_GATEWAY", "NAT_GATEWAY")) {
            mockMvc.perform(get("/api/v1/organizations/{orgId}/resources", orgId)
                            .param("cloudConnectionId", connectionId.toString())
                            .param("resourceType", networkType)
                            .header("Authorization", "Bearer " + ownerToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.totalElements").value(1));
        }

        // 1b. Legacy GET /api/organizations/{orgId}/cloud-connections/{connId}/resources is read-only:
        // returns persisted paged inventory, does NOT invoke AWS discovery or create sync history
        clearInvocations(resourceDiscoveryService);
        mockMvc.perform(get("/api/organizations/{orgId}/cloud-connections/{connId}/resources", orgId, connectionId)
                        .param("page", "0")
                        .param("size", "2")
                        .header("Authorization", "Bearer " + ownerToken))
                .andExpect(status().isOk())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.header().string("Deprecation", "true"))
                .andExpect(jsonPath("$.totalElements").value(11))
                .andExpect(jsonPath("$.content.length()").value(2));
        ResourceDiscoveryTestSupport.assumeCustomerRole(
                verify(resourceDiscoveryService, times(0)),
                any(CloudConnection.class));
        mockMvc.perform(get("/api/v1/organizations/{orgId}/cloud-connections/{connId}/sync-history", orgId, connectionId)
                        .header("Authorization", "Bearer " + ownerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(1));

        // 1c. Resource Graph API returns 11 nodes and 17 extracted edges without calling AWS
        clearInvocations(resourceDiscoveryService);
        mockMvc.perform(get("/api/v1/organizations/{orgId}/resources/graph", orgId)
                        .param("cloudConnectionId", connectionId.toString())
                        .header("Authorization", "Bearer " + ownerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.nodeCount").value(11))
                .andExpect(jsonPath("$.edgeCount").value(17));
        ResourceDiscoveryTestSupport.assumeCustomerRole(
                verify(resourceDiscoveryService, times(0)),
                any(CloudConnection.class));

        // 2. Duplicate delivery safety: re-publish same jobId after SUCCESS
        clearInvocations(resourceDiscoveryService);
        UUID ownerId = createdUserIds.get(0);
        String duplicatePayload = objectMapper.writeValueAsString(
                new CloudDiscoveryJobMessage(jobId1, ownerId, orgId, connectionId));
        rabbitTemplate.convertAndSend(CloudDiscoveryRabbitConfig.DISCOVERY_QUEUE, duplicatePayload);

        waitForQueueMessageCount(CloudDiscoveryRabbitConfig.DISCOVERY_QUEUE, 0, Duration.ofSeconds(5));
        Thread.sleep(300);
        ResourceDiscoveryTestSupport.assumeCustomerRole(
                verify(resourceDiscoveryService, times(0)),
                any(CloudConnection.class));

        mockMvc.perform(get("/api/v1/organizations/{orgId}/resources", orgId)
                        .param("cloudConnectionId", connectionId.toString())
                        .header("Authorization", "Bearer " + ownerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(11));

        // 3. Non-retryable 4xx failure: QUEUED -> IN_PROGRESS -> FAILED, existing inventory preserved
        clearInvocations(resourceDiscoveryService);
        ResourceDiscoveryTestSupport.assumeCustomerRole(
                doThrow(new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid AWS role configuration"))
                        .when(resourceDiscoveryService),
                any(CloudConnection.class));

        MvcResult failResult = mockMvc.perform(post("/api/v1/organizations/{orgId}/cloud-connections/{connId}/discover", orgId, connectionId)
                        .header("Authorization", "Bearer " + ownerToken))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.status").value("QUEUED"))
                .andReturn();

        UUID jobId2 = UUID.fromString(objectMapper.readTree(failResult.getResponse().getContentAsString()).get("jobId").asText());
        JsonNode run2 = pollSyncRunUntilTerminal(ownerToken, orgId, connectionId, jobId2, Duration.ofSeconds(10));
        assertThat(run2.get("syncStatus").asText()).isEqualTo("FAILED");
        assertThat(run2.get("errorSummary").asText()).isEqualTo("Invalid AWS role configuration");
        ResourceDiscoveryTestSupport.assumeCustomerRole(
                verify(resourceDiscoveryService, times(1)),
                any(CloudConnection.class));
        // 4xx rejection dead-letters to DLQ; wait briefly so @AfterEach purge catches it
        rabbitTemplate.receive(CloudDiscoveryRabbitConfig.DISCOVERY_DLQ, 2000);

        // 3b. Duplicate terminal FAILED job delivery: skips execution and stays FAILED
        clearInvocations(resourceDiscoveryService);
        String duplicateFailedPayload = objectMapper.writeValueAsString(
                new CloudDiscoveryJobMessage(jobId2, ownerId, orgId, connectionId));
        rabbitTemplate.convertAndSend(CloudDiscoveryRabbitConfig.DISCOVERY_QUEUE, duplicateFailedPayload);
        waitForQueueMessageCount(CloudDiscoveryRabbitConfig.DISCOVERY_QUEUE, 0, Duration.ofSeconds(5));
        Thread.sleep(300);
        ResourceDiscoveryTestSupport.assumeCustomerRole(
                verify(resourceDiscoveryService, times(0)),
                any(CloudConnection.class));

        mockMvc.perform(get("/api/v1/organizations/{orgId}/cloud-connections/{connId}/sync-history", orgId, connectionId)
                        .header("Authorization", "Bearer " + ownerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(2));

        mockMvc.perform(get("/api/v1/organizations/{orgId}/resources", orgId)
                        .param("cloudConnectionId", connectionId.toString())
                        .header("Authorization", "Bearer " + ownerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(11));

        // 3c. First 5xx failure followed by successful retry
        clearInvocations(resourceDiscoveryService);
        ResourceDiscoveryTestSupport.assumeCustomerRole(
                doThrow(SdkClientException.create("Transient network blip"))
                        .doReturn(fakeCreds)
                        .when(resourceDiscoveryService),
                any(CloudConnection.class));

        MvcResult retrySuccessResult1 = mockMvc.perform(post("/api/v1/organizations/{orgId}/cloud-connections/{connId}/discover", orgId, connectionId)
                        .header("Authorization", "Bearer " + ownerToken))
                .andExpect(status().isAccepted())
                .andReturn();
        UUID jobId3 = UUID.fromString(objectMapper.readTree(retrySuccessResult1.getResponse().getContentAsString()).get("jobId").asText());
        JsonNode run3 = pollSyncRunUntilTerminal(ownerToken, orgId, connectionId, jobId3, Duration.ofSeconds(15));
        assertThat(run3.get("syncStatus").asText()).isEqualTo("SUCCESS");
        assertThat(run3.get("errorSummary").isNull()).isTrue();
        ResourceDiscoveryTestSupport.assumeCustomerRole(
                verify(resourceDiscoveryService, times(2)),
                any(CloudConnection.class));

        // 3d. Multiple (2) 5xx failures followed by successful 3rd attempt
        clearInvocations(resourceDiscoveryService);
        ResourceDiscoveryTestSupport.assumeCustomerRole(
                doThrow(SdkClientException.create("Transient error 1"))
                        .doThrow(SdkClientException.create("Transient error 2"))
                        .doReturn(fakeCreds)
                        .when(resourceDiscoveryService),
                any(CloudConnection.class));

        MvcResult retrySuccessResult2 = mockMvc.perform(post("/api/v1/organizations/{orgId}/cloud-connections/{connId}/discover", orgId, connectionId)
                        .header("Authorization", "Bearer " + ownerToken))
                .andExpect(status().isAccepted())
                .andReturn();
        UUID jobId4 = UUID.fromString(objectMapper.readTree(retrySuccessResult2.getResponse().getContentAsString()).get("jobId").asText());
        JsonNode run4 = pollSyncRunUntilTerminal(ownerToken, orgId, connectionId, jobId4, Duration.ofSeconds(15));
        assertThat(run4.get("syncStatus").asText()).isEqualTo("SUCCESS");
        ResourceDiscoveryTestSupport.assumeCustomerRole(
                verify(resourceDiscoveryService, times(3)),
                any(CloudConnection.class));

        // 3e. All 3 attempts fail with 5xx -> retry exhaustion -> terminal FAILED + DLQ
        clearInvocations(resourceDiscoveryService);
        ResourceDiscoveryTestSupport.assumeCustomerRole(
                doThrow(SdkClientException.create("Persistent AWS outage"))
                        .when(resourceDiscoveryService),
                any(CloudConnection.class));

        MvcResult exhaustedResult = mockMvc.perform(post("/api/v1/organizations/{orgId}/cloud-connections/{connId}/discover", orgId, connectionId)
                        .header("Authorization", "Bearer " + ownerToken))
                .andExpect(status().isAccepted())
                .andReturn();
        UUID jobId5 = UUID.fromString(objectMapper.readTree(exhaustedResult.getResponse().getContentAsString()).get("jobId").asText());
        JsonNode run5 = pollSyncRunUntilTerminal(ownerToken, orgId, connectionId, jobId5, Duration.ofSeconds(15));
        assertThat(run5.get("syncStatus").asText()).isEqualTo("FAILED");
        assertThat(run5.get("errorSummary").asText()).isEqualTo("AWS communication error during resource discovery");
        ResourceDiscoveryTestSupport.assumeCustomerRole(
                verify(resourceDiscoveryService, times(3)),
                any(CloudConnection.class));

        mockMvc.perform(get("/api/v1/organizations/{orgId}/cloud-connections/{connId}/sync-status", orgId, connectionId)
                        .header("Authorization", "Bearer " + ownerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.syncStatus").value("FAILED"))
                .andExpect(jsonPath("$.syncError").value("AWS communication error during resource discovery"));

        Message exhaustedDlq = rabbitTemplate.receive(CloudDiscoveryRabbitConfig.DISCOVERY_DLQ, 5000);
        assertThat(exhaustedDlq).isNotNull();
        assertThat(new String(exhaustedDlq.getBody(), StandardCharsets.UTF_8)).contains(jobId5.toString());

        // 4. Tenant isolation & error codes (401, 403, 404)
        String otherToken = registerAndLogin("Other " + suffix, "other-" + suffix + "@infraxen.test", "StrongPass#2026");

        mockMvc.perform(post("/api/v1/organizations/{orgId}/cloud-connections/{connId}/discover", orgId, connectionId))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(post("/api/v1/organizations/{orgId}/cloud-connections/{connId}/discover", orgId, connectionId)
                        .header("Authorization", "Bearer " + otherToken))
                .andExpect(status().isForbidden());

        mockMvc.perform(get("/api/v1/organizations/{orgId}/cloud-connections/{connId}/sync-status", orgId, connectionId)
                        .header("Authorization", "Bearer " + otherToken))
                .andExpect(status().isForbidden());

        mockMvc.perform(get("/api/v1/organizations/{orgId}/cloud-connections/{connId}/sync-history/{syncRunId}",
                        orgId, connectionId, UUID.randomUUID())
                        .header("Authorization", "Bearer " + ownerToken))
                .andExpect(status().isNotFound());

        // Failed sync preserved the previous 17-edge graph, and cross-org graph access is 403
        mockMvc.perform(get("/api/v1/organizations/{orgId}/resources/graph", orgId)
                        .param("cloudConnectionId", connectionId.toString())
                        .header("Authorization", "Bearer " + ownerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.nodeCount").value(11))
                .andExpect(jsonPath("$.edgeCount").value(17));

        mockMvc.perform(get("/api/v1/organizations/{orgId}/resources/graph", orgId)
                        .param("cloudConnectionId", connectionId.toString())
                        .header("Authorization", "Bearer " + otherToken))
                .andExpect(status().isForbidden());

        // 5. Reconcile obsolete edge when EBS volume is detached on a new successful sync
        ResourceDiscoveryTestSupport.assumeCustomerRole(
                doReturn(fakeCreds).when(resourceDiscoveryService),
                any(CloudConnection.class));
        CloudResource ebsDetached = mockResource(connectionId, "AWS", "EBS_VOLUME", "vol-async-01", "root-vol", "us-east-1", "available");
        ebsDetached.setDetails(Map.of("attachedInstanceIds", List.of()));
        when(awsEc2DiscoveryAdapter.discoverVolumes(any(), any()))
                .thenReturn(List.of(ebsDetached));

        MvcResult reconcileResult = mockMvc.perform(post("/api/v1/organizations/{orgId}/cloud-connections/{connId}/discover", orgId, connectionId)
                        .header("Authorization", "Bearer " + ownerToken))
                .andExpect(status().isAccepted())
                .andReturn();
        UUID reconcileJobId = UUID.fromString(objectMapper.readTree(reconcileResult.getResponse().getContentAsString()).get("jobId").asText());
        JsonNode reconcileRun = pollSyncRunUntilTerminal(ownerToken, orgId, connectionId, reconcileJobId, Duration.ofSeconds(10));
        assertThat(reconcileRun.get("syncStatus").asText()).isEqualTo("SUCCESS");

        mockMvc.perform(get("/api/v1/organizations/{orgId}/resources/graph", orgId)
                        .param("cloudConnectionId", connectionId.toString())
                        .header("Authorization", "Bearer " + ownerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.nodeCount").value(11))
                .andExpect(jsonPath("$.edgeCount").value(16));
    }

    @Test
    void malformedMessageRoutesToDlqAndTransient5xxRetriesThenDeadLetters() throws Exception {
        drainQueue(CloudDiscoveryRabbitConfig.DISCOVERY_DLQ);

        // 1. Malformed message -> immediate DLQ routing (no retry)
        Message malformed = MessageBuilder
                .withBody("{not-valid-json".getBytes(StandardCharsets.UTF_8))
                .setContentType(MessageProperties.CONTENT_TYPE_JSON)
                .build();
        rabbitTemplate.send(CloudDiscoveryRabbitConfig.DISCOVERY_QUEUE, malformed);

        Message dlqMalformed = rabbitTemplate.receive(CloudDiscoveryRabbitConfig.DISCOVERY_DLQ, 5000);
        assertThat(dlqMalformed).isNotNull();
        assertThat(new String(dlqMalformed.getBody(), StandardCharsets.UTF_8)).isEqualTo("{not-valid-json");

        // 2. Transient 5xx -> retried (1 initial + 2 retries = 3 total attempts) -> DLQ
        UUID fakeJobId = UUID.randomUUID();
        UUID fakeUserId = UUID.randomUUID();
        UUID fakeOrgId = UUID.randomUUID();
        UUID fakeConnId = UUID.randomUUID();

        clearInvocations(resourceDiscoveryService);
        doThrow(new ResponseStatusException(HttpStatus.BAD_GATEWAY, "Simulated transient 5xx failure"))
                .when(resourceDiscoveryService)
                .discoverResourcesForJob(eq(fakeJobId), eq(fakeUserId), eq(fakeOrgId), eq(fakeConnId));

        String jobPayload = objectMapper.writeValueAsString(
                new CloudDiscoveryJobMessage(fakeJobId, fakeUserId, fakeOrgId, fakeConnId));
        rabbitTemplate.convertAndSend(CloudDiscoveryRabbitConfig.DISCOVERY_QUEUE, jobPayload);

        Message dlqRetryExhausted = rabbitTemplate.receive(CloudDiscoveryRabbitConfig.DISCOVERY_DLQ, 10000);
        assertThat(dlqRetryExhausted).isNotNull();
        assertThat(new String(dlqRetryExhausted.getBody(), StandardCharsets.UTF_8)).contains(fakeJobId.toString());

        verify(resourceDiscoveryService, times(3))
                .discoverResourcesForJob(eq(fakeJobId), eq(fakeUserId), eq(fakeOrgId), eq(fakeConnId));
    }

    @Test
    void staleQueuedAndInProgressRecoveryAndConcurrentRecoverySafety() throws Exception {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        String ownerToken = registerAndLogin("Stale Owner " + suffix, "stale-" + suffix + "@infraxen.test", "StrongPass#2026");
        UUID orgId = createOrganization(ownerToken, "Stale Recovery Org " + suffix);
        UUID connectionId = createActiveCloudConnection(ownerToken, orgId, "Stale AWS " + suffix, suffix);

        AwsSessionCredentials fakeCreds = AwsSessionCredentials.create("AKIA_TEST", "SECRET_TEST", "TOKEN_TEST");
        ResourceDiscoveryTestSupport.assumeCustomerRole(
                doReturn(fakeCreds).when(resourceDiscoveryService),
                any(CloudConnection.class));
        when(awsEc2DiscoveryAdapter.discoverInstances(any(), any()))
                .thenReturn(List.of(mockResource(connectionId, "AWS", "EC2_INSTANCE", "i-stale-01", "node-1", "us-east-1", "running")));
        when(awsEc2DiscoveryAdapter.discoverVpcs(any(), any())).thenReturn(List.of());
        when(awsEc2DiscoveryAdapter.discoverVolumes(any(), any())).thenReturn(List.of());
        when(awsS3DiscoveryAdapter.discoverBuckets(any(), any())).thenReturn(List.of());

        // Seed an initial successful sync to establish inventory and lastSuccessfulSyncAt
        MvcResult firstDiscover = mockMvc.perform(post("/api/v1/organizations/{orgId}/cloud-connections/{connId}/discover", orgId, connectionId)
                        .header("Authorization", "Bearer " + ownerToken))
                .andExpect(status().isAccepted())
                .andReturn();
        UUID firstJobId = UUID.fromString(objectMapper.readTree(firstDiscover.getResponse().getContentAsString()).get("jobId").asText());
        JsonNode firstRun = pollSyncRunUntilTerminal(ownerToken, orgId, connectionId, firstJobId, Duration.ofSeconds(10));
        assertThat(firstRun.get("syncStatus").asText()).isEqualTo("SUCCESS");

        CloudConnection connAfterFirst = cloudConnectionRepository.findById(connectionId).orElseThrow();
        OffsetDateTime preservedSuccessAt = connAfterFirst.getLastSuccessfulSyncAt();
        assertThat(preservedSuccessAt).isNotNull();

        // Simulate an abandoned IN_PROGRESS run older than 15 minutes
        CloudSyncHistory abandonedInProgress = new CloudSyncHistory();
        abandonedInProgress.setCloudConnectionId(connectionId);
        abandonedInProgress.setOrganizationId(orgId);
        abandonedInProgress.setInitiatedByUserId(createdUserIds.get(0));
        abandonedInProgress.setStartedAt(OffsetDateTime.now().minusMinutes(25));
        abandonedInProgress.setSyncStatus("IN_PROGRESS");
        UUID abandonedId = cloudSyncHistoryRepository.save(abandonedInProgress).getId();

        connAfterFirst.setSyncStatus("IN_PROGRESS");
        connAfterFirst.setLastSyncAttemptAt(OffsetDateTime.now().minusMinutes(20));
        cloudConnectionRepository.save(connAfterFirst);

        // Concurrent recovery attempts: only one should win, the other gets 409 CONFLICT
        UUID ownerId = createdUserIds.get(0);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Callable<String> attempt = () -> {
                try {
                    cloudSyncPersistenceService.markSyncQueued(connectionId, orgId, ownerId);
                    return "WON";
                } catch (ResponseStatusException ex) {
                    return "CONFLICT_" + ex.getStatusCode().value();
                }
            };
            List<Future<String>> futures = pool.invokeAll(List.of(attempt, attempt));
            List<String> outcomes = List.of(
                    futures.get(0).get(5, TimeUnit.SECONDS),
                    futures.get(1).get(5, TimeUnit.SECONDS)
            );
            assertThat(outcomes).containsExactlyInAnyOrder("WON", "CONFLICT_409");
        } finally {
            pool.shutdownNow();
        }

        // Old abandoned IN_PROGRESS row must now be FAILED with completedAt and safe summary
        CloudSyncHistory recoveredOld = cloudSyncHistoryRepository.findById(abandonedId).orElseThrow();
        assertThat(recoveredOld.getSyncStatus()).isEqualTo("FAILED");
        assertThat(recoveredOld.getCompletedAt()).isNotNull();
        assertThat(recoveredOld.getErrorSummary()).isEqualTo("Sync abandoned after stale lock timeout");

        // Connection transitioned to QUEUED with lastSuccessfulSyncAt and inventory preserved
        CloudConnection connRecovered = cloudConnectionRepository.findById(connectionId).orElseThrow();
        assertThat(connRecovered.getSyncStatus()).isEqualTo("QUEUED");
        assertThat(connRecovered.getLastSuccessfulSyncAt()).isEqualTo(preservedSuccessAt);

        mockMvc.perform(get("/api/v1/organizations/{orgId}/resources", orgId)
                        .param("cloudConnectionId", connectionId.toString())
                        .header("Authorization", "Bearer " + ownerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(1));
    }

    @Test
    void lateFinishingStaleWorkerCannotMutateInventoryOrOverwriteNewerRun() throws Exception {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        String ownerToken = registerAndLogin("Owner Ship " + suffix, "ownership-" + suffix + "@infraxen.test", "StrongPass#2026");
        UUID orgId = createOrganization(ownerToken, "Ownership Org " + suffix);
        UUID connectionId = createActiveCloudConnection(ownerToken, orgId, "Ownership AWS " + suffix, suffix);

        AwsSessionCredentials fakeCreds = AwsSessionCredentials.create("AKIA_TEST", "SECRET_TEST", "TOKEN_TEST");
        ResourceDiscoveryTestSupport.assumeCustomerRole(
                doReturn(fakeCreds).when(resourceDiscoveryService),
                any(CloudConnection.class));

        CountDownLatch oldWorkerInAws = new CountDownLatch(1);
        CountDownLatch releaseOldWorker = new CountDownLatch(1);
        AtomicInteger callSeq = new AtomicInteger(0);

        when(awsEc2DiscoveryAdapter.discoverInstances(any(), any())).thenAnswer(inv -> {
            if (callSeq.incrementAndGet() == 1) {
                oldWorkerInAws.countDown();
                assertThat(releaseOldWorker.await(15, TimeUnit.SECONDS)).isTrue();
                return List.of(mockResource(connectionId, "AWS", "EC2_INSTANCE", "i-old-stale", "old-node", "us-east-1", "running"));
            }
            return List.of(mockResource(connectionId, "AWS", "EC2_INSTANCE", "i-new-active", "new-node", "us-east-1", "running"));
        });
        when(awsEc2DiscoveryAdapter.discoverVpcs(any(), any())).thenReturn(List.of());
        when(awsEc2DiscoveryAdapter.discoverVolumes(any(), any())).thenReturn(List.of());
        when(awsS3DiscoveryAdapter.discoverBuckets(any(), any())).thenReturn(List.of());

        // 1. Old run starts discovery on a worker thread and pauses mid-AWS call (no DB lock held)
        UUID ownerId = createdUserIds.get(0);
        ExecutorService oldWorkerPool = Executors.newSingleThreadExecutor();
        Future<?> oldWorkerFuture = oldWorkerPool.submit(() ->
                resourceDiscoveryService.discoverResources(ownerId, orgId, connectionId));
        assertThat(oldWorkerInAws.await(10, TimeUnit.SECONDS)).isTrue();

        // 2. Age old run past 15-minute threshold so new run can take ownership
        CloudConnection conn = cloudConnectionRepository.findById(connectionId).orElseThrow();
        conn.setLastSyncAttemptAt(OffsetDateTime.now().minusMinutes(20));
        cloudConnectionRepository.save(conn);

        // 3. New run takes ownership via RabbitMQ and completes SUCCESS
        MvcResult newDiscover = mockMvc.perform(post("/api/v1/organizations/{orgId}/cloud-connections/{connId}/discover", orgId, connectionId)
                        .header("Authorization", "Bearer " + ownerToken))
                .andExpect(status().isAccepted())
                .andReturn();
        UUID newRunId = UUID.fromString(objectMapper.readTree(newDiscover.getResponse().getContentAsString()).get("jobId").asText());
        JsonNode newRun = pollSyncRunUntilTerminal(ownerToken, orgId, connectionId, newRunId, Duration.ofSeconds(10));
        assertThat(newRun.get("syncStatus").asText()).isEqualTo("SUCCESS");

        // 4. Release old worker so it finishes AFTER new run succeeded
        releaseOldWorker.countDown();
        oldWorkerFuture.get(10, TimeUnit.SECONDS);
        oldWorkerPool.shutdownNow();

        // Old run remains FAILED, new run remains SUCCESS, connection remains SUCCESS
        List<CloudSyncHistory> histories = cloudSyncHistoryRepository
                .findAllByCloudConnectionIdAndOrganizationId(connectionId, orgId, org.springframework.data.domain.Pageable.unpaged())
                .getContent();
        CloudSyncHistory oldHistory = histories.stream()
                .filter(h -> !h.getId().equals(newRunId))
                .findFirst()
                .orElseThrow();
        UUID oldRunId = oldHistory.getId();
        assertThat(oldHistory.getSyncStatus()).isEqualTo("FAILED");
        assertThat(oldHistory.getErrorSummary()).isEqualTo("Sync abandoned after stale lock timeout");

        CloudSyncHistory newHistory = cloudSyncHistoryRepository.findById(newRunId).orElseThrow();
        assertThat(newHistory.getSyncStatus()).isEqualTo("SUCCESS");

        mockMvc.perform(get("/api/v1/organizations/{orgId}/cloud-connections/{connId}/sync-status", orgId, connectionId)
                        .header("Authorization", "Bearer " + ownerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.syncStatus").value("SUCCESS"));

        // Inventory has ONLY new run's ACTIVE resource; old run's i-old-stale was rejected and i-new-active was NOT marked STALE
        mockMvc.perform(get("/api/v1/organizations/{orgId}/resources", orgId)
                        .param("cloudConnectionId", connectionId.toString())
                        .header("Authorization", "Bearer " + ownerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.content[0].externalResourceId").value("i-new-active"))
                .andExpect(jsonPath("$.content[0].lifecycleStatus").value("ACTIVE"));

        // 5. Late failure from old run cannot overwrite new run's SUCCESS
        cloudSyncPersistenceService.markSyncFailed(connectionId, orgId, oldRunId, "Late failure from old worker");
        assertThat(cloudConnectionRepository.findById(connectionId).orElseThrow().getSyncStatus()).isEqualTo("SUCCESS");
        assertThat(cloudConnectionRepository.findById(connectionId).orElseThrow().getSyncError()).isNull();

        // 6. Repeated failure and stale recovery never leaves connection stuck in active state
        OffsetDateTime preservedSuccessAt = cloudConnectionRepository.findById(connectionId).orElseThrow().getLastSuccessfulSyncAt();
        ResourceDiscoveryTestSupport.assumeCustomerRole(
                doThrow(SdkClientException.create("Outage during recovery"))
                        .when(resourceDiscoveryService),
                any(CloudConnection.class));

        MvcResult failAfterRecovery = mockMvc.perform(post("/api/v1/organizations/{orgId}/cloud-connections/{connId}/discover", orgId, connectionId)
                        .header("Authorization", "Bearer " + ownerToken))
                .andExpect(status().isAccepted())
                .andReturn();
        UUID failRunId = UUID.fromString(objectMapper.readTree(failAfterRecovery.getResponse().getContentAsString()).get("jobId").asText());
        JsonNode failRun = pollSyncRunUntilTerminal(ownerToken, orgId, connectionId, failRunId, Duration.ofSeconds(15));
        assertThat(failRun.get("syncStatus").asText()).isEqualTo("FAILED");
        rabbitTemplate.receive(CloudDiscoveryRabbitConfig.DISCOVERY_DLQ, 2000);

        CloudConnection afterFailure = cloudConnectionRepository.findById(connectionId).orElseThrow();
        assertThat(afterFailure.getSyncStatus()).isEqualTo("FAILED");
        assertThat(afterFailure.getLastSuccessfulSyncAt()).isEqualTo(preservedSuccessAt);

        // Connection is immediately eligible for another sync that succeeds
        ResourceDiscoveryTestSupport.assumeCustomerRole(
                doReturn(fakeCreds).when(resourceDiscoveryService),
                any(CloudConnection.class));
        MvcResult recoverSuccess = mockMvc.perform(post("/api/v1/organizations/{orgId}/cloud-connections/{connId}/discover", orgId, connectionId)
                        .header("Authorization", "Bearer " + ownerToken))
                .andExpect(status().isAccepted())
                .andReturn();
        UUID recoverSuccessId = UUID.fromString(objectMapper.readTree(recoverSuccess.getResponse().getContentAsString()).get("jobId").asText());
        JsonNode recoveredRun = pollSyncRunUntilTerminal(ownerToken, orgId, connectionId, recoverSuccessId, Duration.ofSeconds(10));
        assertThat(recoveredRun.get("syncStatus").asText()).isEqualTo("SUCCESS");
    }

    private String registerAndLogin(String name, String email, String password) throws Exception {
        String registerBody = objectMapper.writeValueAsString(Map.of(
                "name", name,
                "email", email,
                "password", password
        ));
        MvcResult regResult = mockMvc.perform(post("/api/v1/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(registerBody))
                .andExpect(status().isCreated())
                .andReturn();

        JsonNode regJson = objectMapper.readTree(regResult.getResponse().getContentAsString());
        createdUserIds.add(UUID.fromString(regJson.get("id").asText()));

        String loginBody = objectMapper.writeValueAsString(Map.of(
                "email", email,
                "password", password
        ));
        MvcResult loginResult = mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(loginBody))
                .andExpect(status().isOk())
                .andReturn();

        return objectMapper.readTree(loginResult.getResponse().getContentAsString()).get("accessToken").asText();
    }

    private UUID createOrganization(String token, String name) throws Exception {
        String body = objectMapper.writeValueAsString(Map.of("name", name));
        MvcResult result = mockMvc.perform(post("/api/v1/organizations")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isCreated())
                .andReturn();

        UUID orgId = UUID.fromString(objectMapper.readTree(result.getResponse().getContentAsString()).get("id").asText());
        createdOrganizationIds.add(orgId);
        return orgId;
    }

    private UUID createActiveCloudConnection(String token, UUID orgId, String name, String suffix) throws Exception {
        String body = objectMapper.writeValueAsString(Map.of(
                "connectionName", name,
                "roleArn", "arn:aws:iam::123456789012:role/InfraXenTest-" + suffix,
                "region", "us-east-1"
        ));
        MvcResult result = mockMvc.perform(post("/api/v1/organizations/{orgId}/cloud-connections", orgId)
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isCreated())
                .andReturn();

        UUID connectionId = UUID.fromString(objectMapper.readTree(result.getResponse().getContentAsString()).get("id").asText());
        createdConnectionIds.add(connectionId);

        CloudConnection connection = cloudConnectionRepository.findById(connectionId).orElseThrow();
        connection.setStatus("ACTIVE");
        cloudConnectionRepository.save(connection);

        return connectionId;
    }

    private JsonNode pollSyncRunUntilTerminal(
            String token,
            UUID orgId,
            UUID connectionId,
            UUID syncRunId,
            Duration timeout) throws Exception {

        Instant deadline = Instant.now().plus(timeout);
        while (Instant.now().isBefore(deadline)) {
            MvcResult res = mockMvc.perform(get("/api/v1/organizations/{orgId}/cloud-connections/{connId}/sync-history/{syncRunId}",
                            orgId, connectionId, syncRunId)
                            .header("Authorization", "Bearer " + token))
                    .andExpect(status().isOk())
                    .andReturn();

            JsonNode node = objectMapper.readTree(res.getResponse().getContentAsString());
            String syncStatus = node.get("syncStatus").asText();
            if ("SUCCESS".equals(syncStatus) || "FAILED".equals(syncStatus)) {
                return node;
            }
            Thread.sleep(150);
        }
        throw new AssertionError("Timed out waiting for syncRunId=" + syncRunId + " to reach terminal status");
    }

    private void waitForQueueMessageCount(String queueName, int expectedCount, Duration timeout) throws InterruptedException {
        Instant deadline = Instant.now().plus(timeout);
        while (Instant.now().isBefore(deadline)) {
            var info = rabbitAdmin.getQueueInfo(queueName);
            if (info != null && info.getMessageCount() == expectedCount) {
                return;
            }
            Thread.sleep(100);
        }
    }

    private void drainQueue(String queueName) {
        rabbitAdmin.purgeQueue(queueName, false);
    }

    private CloudResource mockResource(
            UUID cloudConnectionId,
            String provider,
            String resourceType,
            String externalResourceId,
            String resourceName,
            String region,
            String status) {
        CloudResource resource = new CloudResource();
        resource.setCloudConnectionId(cloudConnectionId);
        resource.setProvider(provider);
        resource.setResourceType(resourceType);
        resource.setExternalResourceId(externalResourceId);
        resource.setResourceName(resourceName);
        resource.setRegion(region);
        resource.setStatus(status);
        resource.setDetails(Map.of("mocked", true));
        return resource;
    }
}
