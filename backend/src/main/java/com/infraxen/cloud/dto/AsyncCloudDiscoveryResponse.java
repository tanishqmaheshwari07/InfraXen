package com.infraxen.cloud.dto;

import java.time.OffsetDateTime;
import java.util.UUID;

public record AsyncCloudDiscoveryResponse(
        UUID jobId,
        UUID organizationId,
        UUID cloudConnectionId,
        String status,
        String message,
        OffsetDateTime submittedAt
) {

    public static final String QUEUED_MESSAGE =
            "Cloud discovery job accepted and queued for processing";

    public static AsyncCloudDiscoveryResponse queued(
            UUID jobId,
            UUID organizationId,
            UUID cloudConnectionId,
            OffsetDateTime submittedAt) {
        return new AsyncCloudDiscoveryResponse(
                jobId,
                organizationId,
                cloudConnectionId,
                "QUEUED",
                QUEUED_MESSAGE,
                submittedAt
        );
    }
}
