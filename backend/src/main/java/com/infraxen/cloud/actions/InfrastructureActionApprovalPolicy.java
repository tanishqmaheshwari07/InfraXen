package com.infraxen.cloud.actions;

import com.infraxen.organization.entity.OrganizationRole;
import org.springframework.stereotype.Component;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Deterministic backend policy governing:
 * 1) Approval authority by action safety classification (strongest classification wins):
 *    - Destructive actions -> OWNER approval required
 *    - Disruptive or security-sensitive actions -> ADMIN or OWNER approval required
 *    - Safe actions (none of the above) -> approval not required
 *    - Unknown/missing/incomplete descriptors -> fail closed (OWNER approval required)
 * 2) Separation of duties: requester and approver must be distinct non-null users.
 * 3) Execution authorization boundary: approval alone never authorizes execution.
 */
@Component
public class InfrastructureActionApprovalPolicy {

    public InfrastructureActionApprovalRequirement evaluate(InfrastructureActionDescriptor descriptor) {
        if (descriptor == null
                || descriptor.actionType() == null
                || descriptor.expectedResourceType() == null
                || descriptor.expectedResourceType().isBlank()) {
            return new InfrastructureActionApprovalRequirement(
                    true,
                    InfrastructureActionApprovalStatus.REQUIRED,
                    OrganizationRole.OWNER,
                    OrganizationRole.ADMIN,
                    true,
                    false,
                    "Fail-closed policy: missing or incomplete action descriptor requires OWNER approval."
            );
        }

        List<String> classifications = new ArrayList<>();
        if (descriptor.destructive()) {
            classifications.add("destructive");
        }
        if (descriptor.disruptive()) {
            classifications.add("disruptive");
        }
        if (descriptor.securitySensitive()) {
            classifications.add("security-sensitive");
        }

        boolean requiresApproval = !classifications.isEmpty() || descriptor.requiresApproval();
        if (!requiresApproval) {
            return new InfrastructureActionApprovalRequirement(
                    false,
                    InfrastructureActionApprovalStatus.NOT_REQUIRED,
                    null,
                    OrganizationRole.ADMIN,
                    false,
                    false,
                    "Approval not required by policy: action has no destructive, disruptive, or security-sensitive classifications."
            );
        }

        // Strongest applicable classification wins: destructive -> OWNER; otherwise ADMIN (ADMIN or OWNER).
        OrganizationRole minimumApprover = descriptor.destructive()
                ? OrganizationRole.OWNER
                : OrganizationRole.ADMIN;
        OrganizationRole minimumExecutor = descriptor.destructive()
                ? OrganizationRole.OWNER
                : OrganizationRole.ADMIN;

        String reason = classifications.isEmpty()
                ? "Approval required by action descriptor policy."
                : "Approval required by policy: action is " + String.join(", ", classifications) + ".";

        return new InfrastructureActionApprovalRequirement(
                true,
                InfrastructureActionApprovalStatus.REQUIRED,
                minimumApprover,
                minimumExecutor,
                true,
                false,
                reason
        );
    }

    public InfrastructureActionApprovalRequirement evaluateActionType(
            String rawActionType,
            InfrastructureActionRegistry registry) {

        if (registry == null || rawActionType == null || rawActionType.isBlank()) {
            return new InfrastructureActionApprovalRequirement(
                    true,
                    InfrastructureActionApprovalStatus.REQUIRED,
                    OrganizationRole.OWNER,
                    OrganizationRole.ADMIN,
                    true,
                    false,
                    "Fail-closed policy: unknown or unspecified action type requires OWNER approval."
            );
        }
        return registry.findDescriptor(rawActionType)
                .map(this::evaluate)
                .orElseGet(() -> new InfrastructureActionApprovalRequirement(
                        true,
                        InfrastructureActionApprovalStatus.REQUIRED,
                        OrganizationRole.OWNER,
                        OrganizationRole.ADMIN,
                        true,
                        false,
                        "Fail-closed policy: unregistered action type cannot bypass approval."
                ));
    }

    /**
     * Separation-of-duties policy check: for actions requiring approval, requester and approver
     * must be distinct, non-null identities. Missing identities fail closed.
     */
    public boolean isApproverDistinctFromRequester(UUID requesterUserId, UUID approverUserId) {
        if (requesterUserId == null || approverUserId == null) {
            return false;
        }
        return !requesterUserId.equals(approverUserId);
    }

    /**
     * Server-side policy helper separating approval decisions from execution authorization.
     *
     * <p>Future execution paths MUST construct {@link ServerSideExecutionContext} exclusively
     * from trusted server-side state (never from client-supplied booleans, roles, or DTOs):
     * authenticated principal, current DB organization membership and role, tenant-scoped
     * connection/resource lookup, registered descriptor, current resource preconditions,
     * persisted non-expired/non-revoked approval record, requester != approver separation,
     * and execution eligibility ({@code executionSupported}, always {@code false} in Chunk 2.2).
     */
    public boolean isExecutionAuthorized(ServerSideExecutionContext context) {
        if (context == null || !context.executionSupported()) {
            return false;
        }
        if (!context.userAuthenticated()
                || !context.organizationMember()
                || !context.tenantAndResourceScoped()
                || context.actorUserId() == null) {
            return false;
        }
        if (context.descriptor() == null
                || context.dryRunStatus() != InfrastructureActionStatus.VALIDATED_DRY_RUN) {
            return false;
        }

        InfrastructureActionApprovalRequirement requirement = evaluate(context.descriptor());
        if (context.actorRole() == null
                || !context.actorRole().hasAtLeast(requirement.minimumExecutorRole())) {
            return false;
        }

        if (!requirement.approvalRequired()) {
            return true;
        }

        InfrastructureActionApprovalDecision decision = context.persistedApprovalDecision();
        if (decision == null || decision.status() != InfrastructureActionApprovalStatus.APPROVED) {
            return false;
        }
        if (!isApproverDistinctFromRequester(context.requesterUserId(), decision.decidedByUserId())) {
            return false;
        }
        if (decision.deciderRole() == null
                || requirement.minimumApproverRole() == null
                || !decision.deciderRole().hasAtLeast(requirement.minimumApproverRole())) {
            return false;
        }

        OffsetDateTime checkTime = context.evaluatedAt() != null ? context.evaluatedAt() : OffsetDateTime.now();
        return decision.expiresAt() == null || decision.expiresAt().isAfter(checkTime);
    }

    public record ServerSideExecutionContext(
            boolean userAuthenticated,
            boolean organizationMember,
            UUID actorUserId,
            OrganizationRole actorRole,
            boolean tenantAndResourceScoped,
            InfrastructureActionDescriptor descriptor,
            InfrastructureActionStatus dryRunStatus,
            UUID requesterUserId,
            InfrastructureActionApprovalDecision persistedApprovalDecision,
            boolean executionSupported,
            OffsetDateTime evaluatedAt
    ) {
    }
}
