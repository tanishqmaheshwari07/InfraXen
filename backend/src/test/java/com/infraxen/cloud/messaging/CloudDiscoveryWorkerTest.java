package com.infraxen.cloud.messaging;

import com.infraxen.cloud.service.ResourceDiscoveryService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.amqp.AmqpRejectAndDontRequeueException;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.ObjectMapper;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class CloudDiscoveryWorkerTest {

    @Mock
    private ResourceDiscoveryService resourceDiscoveryService;

    private ObjectMapper objectMapper;
    private CloudDiscoveryWorker worker;

    @BeforeEach
    void setUp() {
        objectMapper = new ObjectMapper();
        worker = new CloudDiscoveryWorker(resourceDiscoveryService, objectMapper);
    }

    @Test
    void processDiscoveryJob_validMessage_invokesDiscoverResourcesForJob() {
        UUID jobId = UUID.randomUUID();
        UUID userId = UUID.randomUUID();
        UUID orgId = UUID.randomUUID();
        UUID connectionId = UUID.randomUUID();

        String payload = objectMapper.writeValueAsString(
                new CloudDiscoveryJobMessage(jobId, userId, orgId, connectionId));

        when(resourceDiscoveryService.discoverResourcesForJob(jobId, userId, orgId, connectionId))
                .thenReturn(List.of());

        assertDoesNotThrow(() -> worker.processDiscoveryJob(payload));
        verify(resourceDiscoveryService).discoverResourcesForJob(jobId, userId, orgId, connectionId);
    }

    @Test
    void processDiscoveryJob_malformedOrIncompleteMessage_rejectsWithoutRequeue() {
        assertThrows(AmqpRejectAndDontRequeueException.class,
                () -> worker.processDiscoveryJob("{not-valid-json"));
        assertThrows(AmqpRejectAndDontRequeueException.class,
                () -> worker.processDiscoveryJob("   "));
        assertThrows(AmqpRejectAndDontRequeueException.class,
                () -> worker.processDiscoveryJob("{\"jobId\":\"" + UUID.randomUUID() + "\"}"));

        verifyNoInteractions(resourceDiscoveryService);
    }

    @Test
    void processDiscoveryJob_nonRetryable4xxException_rejectsWithoutRequeue() {
        UUID jobId = UUID.randomUUID();
        UUID userId = UUID.randomUUID();
        UUID orgId = UUID.randomUUID();
        UUID connectionId = UUID.randomUUID();

        String payload = objectMapper.writeValueAsString(
                new CloudDiscoveryJobMessage(jobId, userId, orgId, connectionId));

        when(resourceDiscoveryService.discoverResourcesForJob(jobId, userId, orgId, connectionId))
                .thenThrow(new ResponseStatusException(HttpStatus.FORBIDDEN, "Denied"));

        assertThrows(AmqpRejectAndDontRequeueException.class,
                () -> worker.processDiscoveryJob(payload));
    }

    @Test
    void processDiscoveryJob_transient5xxException_rethrowsForBoundedRetry() {
        UUID jobId = UUID.randomUUID();
        UUID userId = UUID.randomUUID();
        UUID orgId = UUID.randomUUID();
        UUID connectionId = UUID.randomUUID();

        String payload = objectMapper.writeValueAsString(
                new CloudDiscoveryJobMessage(jobId, userId, orgId, connectionId));

        when(resourceDiscoveryService.discoverResourcesForJob(jobId, userId, orgId, connectionId))
                .thenThrow(new ResponseStatusException(HttpStatus.BAD_GATEWAY, "AWS transient error"));

        assertThrows(ResponseStatusException.class,
                () -> worker.processDiscoveryJob(payload));
    }
}
