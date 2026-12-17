package com.infraxen.cloud.dto;

import com.infraxen.cloud.actions.InfrastructureActionAuditEventType;

import java.time.OffsetDateTime;
import java.util.Map;
import java.util.UUID;

public record InfrastructureActionAuditEventResponse(
        UUID eventId,
        UUID organizationId,
        UUID actionRequestId,
        UUID actorUserId,
        InfrastructureActionAuditEventType eventType,
        String previousState,
        String newState,
        Map<String, Object> eventDetails,
        OffsetDateTime createdAt
) {
}
