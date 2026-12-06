package com.infraxen.cloud.service;

import com.infraxen.cloud.dto.AsyncCloudDiscoveryResponse;
import com.infraxen.cloud.entity.CloudConnection;
import com.infraxen.cloud.messaging.CloudDiscoveryJobMessage;
import com.infraxen.cloud.messaging.CloudDiscoveryRabbitConfig;
import com.infraxen.cloud.service.impl.CloudSyncPersistenceService;
import com.infraxen.cloud.service.impl.CloudSyncPersistenceService.SyncStartResult;
import com.infraxen.organization.entity.OrganizationRole;
import com.infraxen.organization.security.OrganizationContext;
import com.infraxen.organization.service.OrganizationAuthorizationService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.amqp.AmqpConnectException;
import org.springframework.amqp.core.MessagePostProcessor;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.ObjectMapper;

import java.time.OffsetDateTime;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class AsyncCloudDiscoveryServiceTest {

    @Mock
    private RabbitTemplate rabbitTemplate;

    @Mock
    private OrganizationAuthorizationService authorizationService;

    @Mock
    private CloudSyncPersistenceService cloudSyncPersistenceService;

    private ObjectMapper objectMapper;
    private AsyncCloudDiscoveryService asyncCloudDiscoveryService;

    private UUID userId;
    private UUID orgId;
    private UUID connectionId;
    private UUID jobId;
    private CloudConnection activeConnection;

    @BeforeEach
    void setUp() {
        objectMapper = new ObjectMapper();
        asyncCloudDiscoveryService = new AsyncCloudDiscoveryService(
                rabbitTemplate,
                objectMapper,
                authorizationService,
                cloudSyncPersistenceService
        );

        userId = UUID.randomUUID();
        orgId = UUID.randomUUID();
        connectionId = UUID.randomUUID();
        jobId = UUID.randomUUID();

        activeConnection = new CloudConnection();
        activeConnection.setId(connectionId);
        activeConnection.setOrganizationId(orgId);
        activeConnection.setStatus("ACTIVE");
        activeConnection.setLastSyncAttemptAt(OffsetDateTime.now());
    }

    @Test
    void enqueueDiscovery_validAdmin_publishesPersistentJobAndReturnsQueuedResponse() {
        when(authorizationService.requireRole(userId, orgId, OrganizationRole.ADMIN))
                .thenReturn(new OrganizationContext(userId, orgId, OrganizationRole.ADMIN));
        when(cloudSyncPersistenceService.markSyncQueued(connectionId, orgId, userId))
                .thenReturn(new SyncStartResult(activeConnection, jobId, false));

        AsyncCloudDiscoveryResponse response =
                asyncCloudDiscoveryService.enqueueDiscovery(userId, orgId, connectionId);

        assertEquals(jobId, response.jobId());
        assertEquals(orgId, response.organizationId());
        assertEquals(connectionId, response.cloudConnectionId());
        assertEquals("QUEUED", response.status());
        assertEquals(AsyncCloudDiscoveryResponse.QUEUED_MESSAGE, response.message());
        assertNotNull(response.submittedAt());

        ArgumentCaptor<String> payloadCaptor = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<CorrelationData> corrCaptor = ArgumentCaptor.forClass(CorrelationData.class);
        verify(rabbitTemplate).convertAndSend(
                eq(""),
                eq(CloudDiscoveryRabbitConfig.DISCOVERY_QUEUE),
                payloadCaptor.capture(),
                any(MessagePostProcessor.class),
                corrCaptor.capture()
        );

        assertEquals(jobId.toString(), corrCaptor.getValue().getId());

        CloudDiscoveryJobMessage parsed =
                objectMapper.readValue(payloadCaptor.getValue(), CloudDiscoveryJobMessage.class);
        assertEquals(jobId, parsed.jobId());
        assertEquals(userId, parsed.userId());
        assertEquals(orgId, parsed.organizationId());
        assertEquals(connectionId, parsed.cloudConnectionId());
    }

    @Test
    void enqueueDiscovery_rabbitPublishFailure_marksSyncFailedAndThrows503() {
        when(authorizationService.requireRole(userId, orgId, OrganizationRole.ADMIN))
                .thenReturn(new OrganizationContext(userId, orgId, OrganizationRole.ADMIN));
        when(cloudSyncPersistenceService.markSyncQueued(connectionId, orgId, userId))
                .thenReturn(new SyncStartResult(activeConnection, jobId, false));
        doThrow(new AmqpConnectException(new RuntimeException("Broker down")))
                .when(rabbitTemplate)
                .convertAndSend(
                        anyString(),
                        anyString(),
                        any(Object.class),
                        any(MessagePostProcessor.class),
                        any(CorrelationData.class)
                );

        ResponseStatusException ex = assertThrows(
                ResponseStatusException.class,
                () -> asyncCloudDiscoveryService.enqueueDiscovery(userId, orgId, connectionId)
        );

        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, ex.getStatusCode());
        verify(cloudSyncPersistenceService).markSyncFailed(
                connectionId, orgId, jobId, "Failed to queue cloud discovery job");
    }

    @Test
    void enqueueDiscovery_nonAdmin_throwsForbiddenWithoutQueueing() {
        when(authorizationService.requireRole(userId, orgId, OrganizationRole.ADMIN))
                .thenThrow(new ResponseStatusException(HttpStatus.FORBIDDEN, "Insufficient organization permissions"));

        ResponseStatusException ex = assertThrows(
                ResponseStatusException.class,
                () -> asyncCloudDiscoveryService.enqueueDiscovery(userId, orgId, connectionId)
        );

        assertEquals(HttpStatus.FORBIDDEN, ex.getStatusCode());
        verifyNoInteractions(cloudSyncPersistenceService, rabbitTemplate);
    }
}
