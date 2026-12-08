package com.infraxen.cloud.messaging;

import com.infraxen.cloud.service.impl.CloudSyncPersistenceService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.retry.RejectAndDontRequeueRecoverer;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;

@Component
public class CloudDiscoveryMessageRecoverer extends RejectAndDontRequeueRecoverer {

    private static final Logger logger =
            LoggerFactory.getLogger(CloudDiscoveryMessageRecoverer.class);

    private final CloudSyncPersistenceService cloudSyncPersistenceService;
    private final ObjectMapper objectMapper;

    public CloudDiscoveryMessageRecoverer(
            CloudSyncPersistenceService cloudSyncPersistenceService,
            ObjectMapper objectMapper) {
        this.cloudSyncPersistenceService = cloudSyncPersistenceService;
        this.objectMapper = objectMapper;
    }

    @Override
    public void recover(Message message, Throwable cause) {
        if (message != null && message.getBody() != null) {
            String payload = new String(message.getBody(), StandardCharsets.UTF_8);
            try {
                CloudDiscoveryJobMessage job =
                        objectMapper.readValue(payload, CloudDiscoveryJobMessage.class);
                if (job != null
                        && job.jobId() != null
                        && job.organizationId() != null
                        && job.cloudConnectionId() != null) {
                    String errorSummary = extractSafeErrorSummary(cause);
                    cloudSyncPersistenceService.markSyncFailed(
                            job.cloudConnectionId(),
                            job.organizationId(),
                            job.jobId(),
                            errorSummary
                    );
                    logger.error(
                            "Exhausted retries for cloud discovery job={} organization={} connection={} reason={}",
                            job.jobId(),
                            job.organizationId(),
                            job.cloudConnectionId(),
                            errorSummary
                    );
                }
            } catch (Exception ex) {
                logger.warn("Unable to persist terminal failure for exhausted discovery message: {}",
                        ex.getClass().getSimpleName());
            }
        }

        super.recover(message, cause);
    }

    private String extractSafeErrorSummary(Throwable cause) {
        Throwable current = cause;
        while (current != null) {
            if (current instanceof ResponseStatusException rse
                    && rse.getReason() != null
                    && !rse.getReason().isBlank()) {
                return rse.getReason();
            }
            current = current.getCause();
        }
        return "Cloud resource discovery failed after retries";
    }
}
