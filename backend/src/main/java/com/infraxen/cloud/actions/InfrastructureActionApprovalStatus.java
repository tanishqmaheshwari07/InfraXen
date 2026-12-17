package com.infraxen.cloud.actions;

/**
 * Approval lifecycle states for future infrastructure action governance.
 * Chunk 2.1 evaluates policy requirements (NOT_REQUIRED / REQUIRED) without
 * persisting approval workflows or enabling execution.
 */
public enum InfrastructureActionApprovalStatus {
    NOT_REQUIRED,
    REQUIRED,
    PENDING,
    APPROVED,
    REJECTED,
    EXPIRED,
    CANCELLED
}
