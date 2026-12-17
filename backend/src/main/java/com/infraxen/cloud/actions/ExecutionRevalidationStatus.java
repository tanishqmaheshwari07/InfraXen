package com.infraxen.cloud.actions;

/**
 * Fail-closed classification of execution snapshot revalidation outcomes.
 */
public enum ExecutionRevalidationStatus {
    ELIGIBLE,
    INELIGIBLE_LIFECYCLE,
    INELIGIBLE_APPROVAL_POLICY,
    INELIGIBLE_CONNECTION,
    INELIGIBLE_TARGET,
    INELIGIBLE_INVENTORY,
    INELIGIBLE_PRECONDITIONS,
    INELIGIBLE_FEATURE_DISABLED,
    INELIGIBLE_SNAPSHOT
}
