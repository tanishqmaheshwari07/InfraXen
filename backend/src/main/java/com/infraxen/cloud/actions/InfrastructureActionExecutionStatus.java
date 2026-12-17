package com.infraxen.cloud.actions;

/**
 * Execution lifecycle states for an approved infrastructure action request.
 * Kept intentionally separate from {@link InfrastructureActionLifecycleStatus}
 * (planning lifecycle), {@link InfrastructureActionApprovalStatus} (governance
 * approval), and {@link InfrastructureActionStatus} (dry-run validation).
 */
public enum InfrastructureActionExecutionStatus {
    /** Execution request accepted, durable job queued, awaiting worker claim. */
    QUEUED,
    /** Worker acquired execution lease and is performing pre-checks/mutation/verification. */
    RUNNING,
    /** Target mutation succeeded and post-action verification confirmed expected state. */
    SUCCEEDED,
    /** Non-recoverable failure before mutation acceptance or after exhausted pre-mutation retries. */
    FAILED,
    /** Execution exceeded its deadline before a terminal outcome could be confirmed. */
    TIMED_OUT,
    /** Remote AWS mutation may have been accepted; requires read-only reconciliation before any retry. */
    UNKNOWN,
    /** Queued execution cancelled before a worker claimed RUNNING. */
    CANCELLED;

    public boolean isTerminal() {
        return this == SUCCEEDED
                || this == FAILED
                || this == TIMED_OUT
                || this == CANCELLED;
    }

    public boolean isActiveOrUncertain() {
        return this == QUEUED || this == RUNNING || this == UNKNOWN;
    }

    public boolean isReconcilable() {
        return this == UNKNOWN;
    }
}
