package com.infraxen.cloud.actions;

import java.util.Objects;

/**
 * Server-side execution eligibility contract composing
 * {@link InfrastructureActionApprovalPolicy.ServerSideExecutionContext} with
 * runtime feature-flag and connection/lifecycle checks without duplicating fields.
 */
public record InfrastructureActionExecutionEligibility(
        InfrastructureActionApprovalPolicy.ServerSideExecutionContext approvalContext,
        InfrastructureActionLifecycleStatus requestLifecycleStatus,
        boolean connectionActive,
        boolean awsProvider,
        boolean targetConfirmationMatches,
        boolean featureFlagEnabled,
        boolean actionTypeExecutionEnabled
) {
    public InfrastructureActionExecutionEligibility {
        Objects.requireNonNull(approvalContext, "approvalContext is required");
    }

    public boolean isEligible(InfrastructureActionApprovalPolicy approvalPolicy) {
        if (approvalPolicy == null) {
            return false;
        }
        if (!featureFlagEnabled || !actionTypeExecutionEnabled) {
            return false;
        }
        if (requestLifecycleStatus != InfrastructureActionLifecycleStatus.PLANNED) {
            return false;
        }
        if (!connectionActive || !awsProvider || !targetConfirmationMatches) {
            return false;
        }
        return approvalPolicy.isExecutionAuthorized(approvalContext);
    }
}
