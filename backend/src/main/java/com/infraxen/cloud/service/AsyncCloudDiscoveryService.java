package com.infraxen.cloud.service;

import com.infraxen.cloud.dto.AsyncCloudDiscoveryResponse;
import com.infraxen.cloud.messaging.CloudDiscoveryJobMessage;
import com.infraxen.cloud.messaging.CloudDiscoveryRabbitConfig;
import com.infraxen.cloud.service.impl.CloudSyncPersistenceService;
import com.infraxen.cloud.service.impl.CloudSyncPersistenceService.SyncStartResult;
import com.infraxen.organization.entity.OrganizationRole;
import com.infraxen.organization.service.OrganizationAuthorizationService;

import lombok.RequiredArgsConstructor;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

import java.time.OffsetDateTime;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class AsyncCloudDiscoveryService {

    private static final Logger logger =
            LoggerFactory.getLogger(AsyncCloudDiscoveryService.class);

    private final RabbitTemplate rabbitTemplate;
    private final ObjectMapper objectMapper;
    private final OrganizationAuthorizationService authorizationService;
    private final CloudSyncPersistenceService cloudSyncPersistenceService;

    public AsyncCloudDiscoveryResponse enqueueDiscovery(
            UUID userId,
            UUID organizationId,
            UUID cloudConnectionId) {

        authorizationService.requireRole(
                userId,
                organizationId,
                OrganizationRole.ADMIN
        );

        SyncStartResult syncStart = cloudSyncPersistenceService.markSyncQueued(
                cloudConnectionId,
                organizationId,
                userId
        );

        UUID jobId = syncStart.syncRunId();
        OffsetDateTime submittedAt = syncStart.connection().getLastSyncAttemptAt() != null
                ? syncStart.connection().getLastSyncAttemptAt()
                : OffsetDateTime.now();

        CloudDiscoveryJobMessage jobMessage = new CloudDiscoveryJobMessage(
                jobId,
                userId,
                organizationId,
                cloudConnectionId
        );

        try {
            String payload = objectMapper.writeValueAsString(jobMessage);

            rabbitTemplate.convertAndSend(
                    "",
                    CloudDiscoveryRabbitConfig.DISCOVERY_QUEUE,
                    payload,
                    amqpMessage -> {
                        amqpMessage.getMessageProperties()
                                .setDeliveryMode(MessageDeliveryMode.PERSISTENT);
                        amqpMessage.getMessageProperties()
                                .setContentType(MessageProperties.CONTENT_TYPE_JSON);
                        amqpMessage.getMessageProperties()
                                .setMessageId(jobId.toString());
                        return amqpMessage;
                    },
                    new CorrelationData(jobId.toString())
            );

            logger.info("Queued async cloud discovery job={} organization={} connection={} status=QUEUED",
                    jobId, organizationId, cloudConnectionId);

            return AsyncCloudDiscoveryResponse.queued(
                    jobId,
                    organizationId,
                    cloudConnectionId,
                    submittedAt
            );

        } catch (JacksonException exception) {
            cloudSyncPersistenceService.markSyncFailed(
                    cloudConnectionId,
                    organizationId,
                    jobId,
                    "Failed to serialize cloud discovery job"
            );
            logger.error("Failed to serialize cloud discovery job={} organization={} connection={}",
                    jobId, organizationId, cloudConnectionId);
            throw new ResponseStatusException(
                    HttpStatus.INTERNAL_SERVER_ERROR,
                    "Unable to prepare cloud discovery job"
            );
        } catch (Exception exception) {
            cloudSyncPersistenceService.markSyncFailed(
                    cloudConnectionId,
                    organizationId,
                    jobId,
                    "Failed to queue cloud discovery job"
            );
            logger.error("Failed to publish cloud discovery job={} organization={} connection={} reason={}",
                    jobId, organizationId, cloudConnectionId, exception.getClass().getSimpleName());
            throw new ResponseStatusException(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "Unable to queue cloud discovery job"
            );
        }
    }
}
