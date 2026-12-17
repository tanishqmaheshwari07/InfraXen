package com.infraxen.cloud.actions;

import com.infraxen.cloud.actions.InfrastructureActionApprovalPolicy.ServerSideExecutionContext;
import com.infraxen.organization.entity.OrganizationRole;
import org.junit.jupiter.api.Test;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class InfrastructureActionApprovalPolicyTest {

    private final InfrastructureActionRegistry registry = new InfrastructureActionRegistry();
    private final InfrastructureActionApprovalPolicy policy = new InfrastructureActionApprovalPolicy();

    @Test
    void approvalAuthorityMatrix_assignsStrongestApplicableRoleAndFailsClosed() {
        // 1 & 2. Ordinary disruptive action -> ADMIN or OWNER can approve
        InfrastructureActionDescriptor stopEc2 = registry.getDescriptor(InfrastructureActionType.STOP_EC2_INSTANCE);
        InfrastructureActionApprovalRequirement stopReq = policy.evaluate(stopEc2);
        assertTrue(stopReq.approvalRequired());
        assertEquals(OrganizationRole.ADMIN, stopReq.minimumApproverRole());
        assertTrue(OrganizationRole.ADMIN.hasAtLeast(stopReq.minimumApproverRole()));
        assertTrue(OrganizationRole.OWNER.hasAtLeast(stopReq.minimumApproverRole()));
        assertFalse(OrganizationRole.MEMBER.hasAtLeast(stopReq.minimumApproverRole()));

        // 3, 4, 5, 6. Destructive + disruptive action -> strongest classification wins (OWNER only; ADMIN cannot approve)
        InfrastructureActionDescriptor deleteEbs = registry.getDescriptor(InfrastructureActionType.DELETE_EBS_VOLUME);
        InfrastructureActionApprovalRequirement deleteReq = policy.evaluate(deleteEbs);
        assertTrue(deleteReq.approvalRequired());
        assertEquals(OrganizationRole.OWNER, deleteReq.minimumApproverRole());
        assertFalse(OrganizationRole.ADMIN.hasAtLeast(deleteReq.minimumApproverRole()));
        assertTrue(OrganizationRole.OWNER.hasAtLeast(deleteReq.minimumApproverRole()));
        assertTrue(deleteReq.selfApprovalProhibited());
        assertFalse(deleteReq.executionAuthorizedByApprovalAlone());

        // Multiple non-destructive classifications (disruptive + security-sensitive) -> ADMIN or OWNER
        InfrastructureActionDescriptor modifySg = registry.getDescriptor(InfrastructureActionType.MODIFY_SECURITY_GROUP_INGRESS);
        InfrastructureActionApprovalRequirement sgReq = policy.evaluate(modifySg);
        assertEquals(OrganizationRole.ADMIN, sgReq.minimumApproverRole());
        assertTrue(sgReq.approvalReason().contains("disruptive"));
        assertTrue(sgReq.approvalReason().contains("security-sensitive"));

        // 7. Safe action does not require approval
        InfrastructureActionDescriptor safeDescriptor = new InfrastructureActionDescriptor(
                InfrastructureActionType.STOP_EC2_INSTANCE, "EC2_INSTANCE",
                false, false, false, false, null, "Read-only diagnostic", List.of(), Set.of()
        );
        InfrastructureActionApprovalRequirement safeReq = policy.evaluate(safeDescriptor);
        assertFalse(safeReq.approvalRequired());
        assertEquals(InfrastructureActionApprovalStatus.NOT_REQUIRED, safeReq.approvalStatus());
        assertNull(safeReq.minimumApproverRole());
        assertFalse(safeReq.selfApprovalProhibited());

        // 8. Unknown / incomplete descriptors fail closed with OWNER authority
        InfrastructureActionApprovalRequirement unknownReq = policy.evaluateActionType("DELETE_VPC", registry);
        assertTrue(unknownReq.approvalRequired());
        assertEquals(OrganizationRole.OWNER, unknownReq.minimumApproverRole());

        InfrastructureActionApprovalRequirement nullReq = policy.evaluate(null);
        assertTrue(nullReq.approvalRequired());
        assertEquals(OrganizationRole.OWNER, nullReq.minimumApproverRole());
    }

    @Test
    void separationOfDuties_rejectsSelfApprovalAndMissingIdentities() {
        UUID userA = UUID.randomUUID();
        UUID userB = UUID.randomUUID();

        // 9. Requester cannot approve their own request
        assertFalse(policy.isApproverDistinctFromRequester(userA, userA));

        // 10. Different approver passes identity separation
        assertTrue(policy.isApproverDistinctFromRequester(userA, userB));

        // 11. Missing requester or approver identity fails closed
        assertFalse(policy.isApproverDistinctFromRequester(null, userB));
        assertFalse(policy.isApproverDistinctFromRequester(userA, null));
        assertFalse(policy.isApproverDistinctFromRequester(null, null));
    }

    @Test
    void executionAuthorizationBoundary_enforcesDistinctApproverStrongestRoleAndExecutionSupported() {
        InfrastructureActionDescriptor deleteEbs = registry.getDescriptor(InfrastructureActionType.DELETE_EBS_VOLUME);
        InfrastructureActionDescriptor stopEc2 = registry.getDescriptor(InfrastructureActionType.STOP_EC2_INSTANCE);
        UUID requester = UUID.randomUUID();
        UUID ownerApprover = UUID.randomUUID();
        UUID adminApprover = UUID.randomUUID();
        OffsetDateTime now = OffsetDateTime.now();

        InfrastructureActionApprovalDecision ownerApproved = new InfrastructureActionApprovalDecision(
                InfrastructureActionApprovalStatus.APPROVED,
                ownerApprover,
                OrganizationRole.OWNER,
                "Approved",
                now.minusMinutes(5),
                now.plusHours(1)
        );

        // 12. Approval alone never authorizes execution when executionSupported=false
        assertFalse(policy.isExecutionAuthorized(new ServerSideExecutionContext(
                true, true, ownerApprover, OrganizationRole.OWNER, true,
                deleteEbs, InfrastructureActionStatus.VALIDATED_DRY_RUN, requester, ownerApproved, false, now
        )));

        // Even if executionSupported were true in a future phase:
        // ADMIN cannot approve destructive DELETE_EBS_VOLUME
        InfrastructureActionApprovalDecision adminApproved = new InfrastructureActionApprovalDecision(
                InfrastructureActionApprovalStatus.APPROVED,
                adminApprover,
                OrganizationRole.ADMIN,
                "Admin attempted destructive approval",
                now.minusMinutes(5),
                now.plusHours(1)
        );
        assertFalse(policy.isExecutionAuthorized(new ServerSideExecutionContext(
                true, true, ownerApprover, OrganizationRole.OWNER, true,
                deleteEbs, InfrastructureActionStatus.VALIDATED_DRY_RUN, requester, adminApproved, true, now
        )));

        // Self-approval (requester == approver) is rejected even for OWNER
        InfrastructureActionApprovalDecision selfApproved = new InfrastructureActionApprovalDecision(
                InfrastructureActionApprovalStatus.APPROVED,
                requester,
                OrganizationRole.OWNER,
                "Self-approval",
                now.minusMinutes(5),
                now.plusHours(1)
        );
        assertFalse(policy.isExecutionAuthorized(new ServerSideExecutionContext(
                true, true, ownerApprover, OrganizationRole.OWNER, true,
                stopEc2, InfrastructureActionStatus.VALIDATED_DRY_RUN, requester, selfApproved, true, now
        )));

        // Valid distinct ADMIN approval for disruptive STOP_EC2_INSTANCE with all server-side checks passing
        assertTrue(policy.isExecutionAuthorized(new ServerSideExecutionContext(
                true, true, ownerApprover, OrganizationRole.OWNER, true,
                stopEc2, InfrastructureActionStatus.VALIDATED_DRY_RUN, requester, adminApproved, true, now
        )));
    }
}
