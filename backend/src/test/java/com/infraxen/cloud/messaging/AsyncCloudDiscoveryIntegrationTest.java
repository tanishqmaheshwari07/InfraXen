package com.infraxen.cloud.messaging;

import com.infraxen.cloud.entity.CloudConnection;
import com.infraxen.cloud.entity.CloudResource;
import com.infraxen.cloud.repository.CloudConnectionRepository;
import com.infraxen.cloud.service.impl.AwsEc2DiscoveryAdapter;
import com.infraxen.cloud.service.impl.AwsS3DiscoveryAdapter;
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
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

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

        when(awsEc2DiscoveryAdapter.discoverInstances(any(), any()))
                .thenReturn(List.of(mockResource(connectionId, "AWS", "EC2_INSTANCE", "i-async-01", "web-node", "us-east-1", "running")));
        when(awsEc2DiscoveryAdapter.discoverVpcs(any(), any()))
                .thenReturn(List.of(mockResource(connectionId, "AWS", "VPC", "vpc-async-01", "main-vpc", "us-east-1", "available")));
        when(awsEc2DiscoveryAdapter.discoverVolumes(any(), any()))
                .thenReturn(List.of(mockResource(connectionId, "AWS", "EBS_VOLUME", "vol-async-01", "root-vol", "us-east-1", "in-use")));
        when(awsS3DiscoveryAdapter.discoverBuckets(any(), any()))
                .thenReturn(List.of(mockResource(connectionId, "AWS", "S3_BUCKET", "bucket-async-" + suffix, "bucket-async-" + suffix, "us-east-1", "ACTIVE")));

        // 1. Happy path: POST /discover -> 202 QUEUED -> worker -> SUCCESS + 4 resources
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
        assertThat(run1.get("discoveredCount").asInt()).isEqualTo(4);
        assertThat(run1.get("createdCount").asInt()).isEqualTo(4);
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
                .andExpect(jsonPath("$.totalElements").value(4))
                .andExpect(jsonPath("$.content[0].lifecycleStatus").value("ACTIVE"));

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
                .andExpect(jsonPath("$.totalElements").value(4));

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

        mockMvc.perform(get("/api/v1/organizations/{orgId}/cloud-connections/{connId}/sync-history", orgId, connectionId)
                        .header("Authorization", "Bearer " + ownerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(2));

        mockMvc.perform(get("/api/v1/organizations/{orgId}/resources", orgId)
                        .param("cloudConnectionId", connectionId.toString())
                        .header("Authorization", "Bearer " + ownerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(4));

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
