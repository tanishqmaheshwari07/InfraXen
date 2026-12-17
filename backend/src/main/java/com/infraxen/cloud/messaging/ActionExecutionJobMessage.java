package com.infraxen.cloud.messaging;

import java.util.UUID;

/**
 * Minimal durable RabbitMQ payload for queued infrastructure action executions.
 * Contains only routing/lookup identifiers — never approved parameters,
 * credentials, role ARNs, approval state, or actor roles.
 */
public record ActionExecutionJobMessage(
        int schemaVersion,
        UUID executionId,
        UUID organizationId,
        UUID cloudConnectionId
) {
    public static final int CURRENT_SCHEMA_VERSION = 1;

    public static ActionExecutionJobMessage of(
            UUID executionId,
            UUID organizationId,
            UUID cloudConnectionId) {
        return new ActionExecutionJobMessage(
                CURRENT_SCHEMA_VERSION,
                executionId,
                organizationId,
                cloudConnectionId
        );
    }
}
