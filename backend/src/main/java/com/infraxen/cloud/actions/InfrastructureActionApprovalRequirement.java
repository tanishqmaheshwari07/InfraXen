package com.infraxen.cloud.actions;

import com.infraxen.organization.entity.OrganizationRole;

public record InfrastructureActionApprovalRequirement(
        boolean approvalRequired,
        InfrastructureActionApprovalStatus approvalStatus,
        OrganizationRole minimumApproverRole,
        OrganizationRole minimumExecutorRole,
        boolean selfApprovalProhibited,
        boolean executionAuthorizedByApprovalAlone,
        String approvalReason
) {
}
