package com.infraxen.cloud.actions;

import com.infraxen.organization.entity.OrganizationRole;

import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * Contract representing a future persisted approval decision for an infrastructure action.
 * Not persisted in Chunk 2.1; approval alone never authorizes execution.
 */
public record InfrastructureActionApprovalDecision(
        InfrastructureActionApprovalStatus status,
        UUID decidedByUserId,
        OrganizationRole deciderRole,
        String reason,
        OffsetDateTime decidedAt,
        OffsetDateTime expiresAt
) {
}
