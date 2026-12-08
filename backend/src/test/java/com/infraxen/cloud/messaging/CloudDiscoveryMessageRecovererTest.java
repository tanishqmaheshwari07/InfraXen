package com.infraxen.cloud.messaging;

import com.infraxen.cloud.service.impl.CloudSyncPersistenceService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.amqp.AmqpRejectAndDontRequeueException;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageBuilder;
import org.springframework.amqp.rabbit.support.ListenerExecutionFailedException;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

@ExtendWith(MockitoExtension.class)
class CloudDiscoveryMessageRecovererTest {

    @Mock
    private CloudSyncPersistenceService cloudSyncPersistenceService;

    private ObjectMapper objectMapper;
    private CloudDiscoveryMessageRecoverer recoverer;

    @BeforeEach
    void setUp() {
        objectMapper = new ObjectMapper();
        recoverer = new CloudDiscoveryMessageRecoverer(cloudSyncPersistenceService, objectMapper);
    }

    @Test
    void recover_exhaustedValidJob_marksSyncFailedAndRejectsWithoutRequeue() {
        UUID jobId = UUID.randomUUID();
        UUID userId = UUID.randomUUID();
        UUID orgId = UUID.randomUUID();
        UUID connectionId = UUID.randomUUID();

        String payload = objectMapper.writeValueAsString(
                new CloudDiscoveryJobMessage(jobId, userId, orgId, connectionId));
        Message message = MessageBuilder.withBody(payload.getBytes(StandardCharsets.UTF_8)).build();

        Throwable cause = new RuntimeException(
                "Listener failed",
                new ResponseStatusException(HttpStatus.BAD_GATEWAY, "AWS communication error during resource discovery")
        );

        ListenerExecutionFailedException ex = assertThrows(
                ListenerExecutionFailedException.class,
                () -> recoverer.recover(message, cause));
        assertInstanceOf(AmqpRejectAndDontRequeueException.class, ex.getCause());

        verify(cloudSyncPersistenceService).markSyncFailed(
                connectionId,
                orgId,
                jobId,
                "AWS communication error during resource discovery"
        );
    }

    @Test
    void recover_malformedPayload_rejectsWithoutCallingPersistence() {
        Message message = MessageBuilder
                .withBody("{not-json".getBytes(StandardCharsets.UTF_8))
                .build();

        ListenerExecutionFailedException ex = assertThrows(
                ListenerExecutionFailedException.class,
                () -> recoverer.recover(message, new RuntimeException("bad json")));
        assertInstanceOf(AmqpRejectAndDontRequeueException.class, ex.getCause());

        verifyNoInteractions(cloudSyncPersistenceService);
    }
}
