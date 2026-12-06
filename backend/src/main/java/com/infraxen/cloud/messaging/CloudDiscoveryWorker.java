package com.infraxen.cloud.messaging;

import com.infraxen.cloud.service.ResourceDiscoveryService;

import lombok.RequiredArgsConstructor;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.AmqpRejectAndDontRequeueException;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

@Component
@RequiredArgsConstructor
public class CloudDiscoveryWorker {

    private static final Logger logger =
            LoggerFactory.getLogger(CloudDiscoveryWorker.class);

    private final ResourceDiscoveryService resourceDiscoveryService;
    private final ObjectMapper objectMapper;

    @RabbitListener(
            queues = CloudDiscoveryRabbitConfig.DISCOVERY_QUEUE,
            containerFactory = "cloudDiscoveryListenerFactory"
    )
    public void processDiscoveryJob(String message) {
        if (message == null || message.isBlank()) {
            logger.error("Rejected empty cloud discovery job message");
            throw new AmqpRejectAndDontRequeueException("Empty discovery job message");
        }

        CloudDiscoveryJobMessage job;
        try {
            job = objectMapper.readValue(message, CloudDiscoveryJobMessage.class);
        } catch (JacksonException exception) {
            logger.error("Rejected malformed cloud discovery job message");
            throw new AmqpRejectAndDontRequeueException("Malformed discovery job message", exception);
        }

        if (job == null
                || job.jobId() == null
                || job.userId() == null
                || job.organizationId() == null
                || job.cloudConnectionId() == null) {
            logger.error("Rejected incomplete cloud discovery job message");
            throw new AmqpRejectAndDontRequeueException("Incomplete discovery job message");
        }

        logger.info(
                "Starting async cloud discovery job={} organization={} connection={} status=IN_PROGRESS",
                job.jobId(),
                job.organizationId(),
                job.cloudConnectionId()
        );

        try {
            resourceDiscoveryService.discoverResourcesForJob(
                    job.jobId(),
                    job.userId(),
                    job.organizationId(),
                    job.cloudConnectionId()
            );

            logger.info(
                    "Async cloud discovery job completed job={} organization={} connection={} status=SUCCESS",
                    job.jobId(),
                    job.organizationId(),
                    job.cloudConnectionId()
            );
        } catch (ResponseStatusException exception) {
            if (exception.getStatusCode().is4xxClientError()) {
                logger.warn(
                        "Async cloud discovery job rejected without retry job={} organization={} connection={} status={}",
                        job.jobId(),
                        job.organizationId(),
                        job.cloudConnectionId(),
                        exception.getStatusCode().value()
                );
                throw new AmqpRejectAndDontRequeueException(
                        "Non-retryable discovery failure", exception);
            }
            logger.error(
                    "Async cloud discovery job failed job={} organization={} connection={} status={}",
                    job.jobId(),
                    job.organizationId(),
                    job.cloudConnectionId(),
                    exception.getStatusCode().value()
            );
            throw exception;
        }
    }
}
