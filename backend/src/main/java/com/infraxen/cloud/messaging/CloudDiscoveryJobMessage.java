package com.infraxen.cloud.messaging;

import java.util.UUID;

public record CloudDiscoveryJobMessage(
        UUID jobId,
        UUID userId,
        UUID organizationId,
        UUID cloudConnectionId
) {
}