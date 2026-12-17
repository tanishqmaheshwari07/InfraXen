package com.infraxen.cloud.messaging;

import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.AmqpRejectAndDontRequeueException;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

import java.util.UUID;

@Component
@RequiredArgsConstructor
public class ActionExecutionWorker {

    private static final Logger log = LoggerFactory.getLogger(ActionExecutionWorker.class);

    private final ActionExecutionWorkerService workerService;
    private final ObjectMapper objectMapper;

    @RabbitListener(
            queues = ActionExecutionRabbitConfig.EXECUTION_QUEUE,
            containerFactory = "actionExecutionListenerFactory"
    )
    public void processExecutionJob(String message) {
        if (message == null || message.isBlank()) {
            log.error("Rejected empty action execution job message");
            throw new AmqpRejectAndDontRequeueException("Empty action execution job message");
        }

        ActionExecutionJobMessage job;
        try {
            job = objectMapper.readValue(message, ActionExecutionJobMessage.class);
        } catch (JacksonException ex) {
            log.error("Rejected malformed action execution job message");
            throw new AmqpRejectAndDontRequeueException("Malformed action execution job message", ex);
        }

        if (job == null
                || job.executionId() == null
                || job.organizationId() == null
                || job.cloudConnectionId() == null) {
            log.error("Rejected incomplete action execution job message");
            throw new AmqpRejectAndDontRequeueException("Incomplete action execution job message");
        }

        String workerId = "worker-" + UUID.randomUUID().toString().substring(0, 8);
        ActionExecutionWorkerService.ProcessingOutcome outcome =
                workerService.processExecutionMessage(job, workerId);

        if (outcome == ActionExecutionWorkerService.ProcessingOutcome.NOT_FOUND) {
            log.warn(
                    "Action execution job not found executionId={} organizationId={} connectionId={}",
                    job.executionId(), job.organizationId(), job.cloudConnectionId()
            );
            throw new AmqpRejectAndDontRequeueException("Action execution record not found");
        }
    }
}
