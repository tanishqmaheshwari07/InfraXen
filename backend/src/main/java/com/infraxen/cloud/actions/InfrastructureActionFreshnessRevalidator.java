package com.infraxen.cloud.actions;

import com.infraxen.cloud.dto.InfrastructureActionDryRunRequest;
import com.infraxen.cloud.dto.InfrastructureActionPlanResponse;
import com.infraxen.cloud.dto.InfrastructureActionPlanResponse.ActionPrecondition;
import com.infraxen.cloud.entity.CloudConnection;
import com.infraxen.cloud.entity.CloudResource;
import com.infraxen.cloud.entity.CloudResourceRelationship;
import com.infraxen.cloud.entity.InfrastructureActionRequest;
import com.infraxen.cloud.findings.rules.StaleInventoryRule;
import com.infraxen.organization.entity.OrganizationRole;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * Deterministic server-side revalidator verifying that an immutable
 * {@link InfrastructureActionExecutionSnapshot} remains eligible for future
 * execution against current request lifecycle, approval policy, connection
 * state, inventory freshness, target identity, and action preconditions.
 */
@Component
@RequiredArgsConstructor
public class InfrastructureActionFreshnessRevalidator {

    private final InfrastructureActionRegistry actionRegistry;
    private final InfrastructureActionApprovalPolicy approvalPolicy;
    private final InfrastructureActionDryRunEngine dryRunEngine;
    private final InfrastructureActionExecutionProperties executionProperties;

    public ExecutionRevalidationResult revalidate(
            InfrastructureActionExecutionSnapshot snapshot,
            InfrastructureActionRequest request,
            CloudConnection connection,
            CloudResource targetResource,
            List<CloudResource> connectionResources,
            List<CloudResourceRelationship> connectionRelationships,
            UUID actorUserId,
            OrganizationRole actorRole,
            OrganizationRole deciderRole,
            boolean actorAuthenticated,
            boolean actorOrganizationMember,
            OffsetDateTime evaluatedAt) {

        OffsetDateTime now = evaluatedAt != null ? evaluatedAt : OffsetDateTime.now();

        // 1. Snapshot integrity & descriptor verification
        if (snapshot == null || !snapshot.matchesIntegrityDigest()) {
            return ExecutionRevalidationResult.ineligible(
                    ExecutionRevalidationStatus.INELIGIBLE_SNAPSHOT,
                    List.of("Execution snapshot is missing or failed integrity verification."),
                    null,
                    now
            );
        }
        InfrastructureActionDescriptor descriptor = actionRegistry
                .findDescriptor(snapshot.actionType().name())
                .orElse(null);
        if (descriptor == null
                || !descriptor.expectedResourceType().equalsIgnoreCase(snapshot.targetResourceType())) {
            return ExecutionRevalidationResult.ineligible(
                    ExecutionRevalidationStatus.INELIGIBLE_SNAPSHOT,
                    List.of("Execution snapshot action type or target resource type is not registered."),
                    null,
                    now
            );
        }

        // 2. Feature flag & allowlist
        if (executionProperties == null
                || !executionProperties.isExecutionEnabled()
                || !executionProperties.isActionExecutionEnabled(snapshot.actionType())) {
            return ExecutionRevalidationResult.ineligible(
                    ExecutionRevalidationStatus.INELIGIBLE_FEATURE_DISABLED,
                    List.of("Infrastructure action execution is disabled by server configuration."),
                    null,
                    now
            );
        }

        // 3. Request scope, lifecycle & expiration
        if (request == null
                || !snapshot.actionRequestId().equals(request.getId())
                || !snapshot.organizationId().equals(request.getOrganizationId())
                || !snapshot.cloudConnectionId().equals(request.getCloudConnectionId())
                || snapshot.actionType() != request.getActionType()) {
            return ExecutionRevalidationResult.ineligible(
                    ExecutionRevalidationStatus.INELIGIBLE_LIFECYCLE,
                    List.of("Persisted action request does not match execution snapshot scope."),
                    null,
                    now
            );
        }
        if (request.getLifecycleStatus() != InfrastructureActionLifecycleStatus.PLANNED) {
            return ExecutionRevalidationResult.ineligible(
                    ExecutionRevalidationStatus.INELIGIBLE_LIFECYCLE,
                    List.of("Action request lifecycleStatus is " + request.getLifecycleStatus() + "; must be PLANNED."),
                    null,
                    now
            );
        }
        if (request.getExpiresAt() != null && !request.getExpiresAt().isAfter(now)) {
            return ExecutionRevalidationResult.ineligible(
                    ExecutionRevalidationStatus.INELIGIBLE_LIFECYCLE,
                    List.of("Action request has expired."),
                    null,
                    now
            );
        }

        // 4. Approval & current policy checks (including tightened policy after approval)
        InfrastructureActionApprovalRequirement currentRequirement = approvalPolicy.evaluate(descriptor);
        if (currentRequirement.approvalRequired()) {
            if (request.getApprovalStatus() != InfrastructureActionApprovalStatus.APPROVED
                    || request.getDecidedByUserId() == null) {
                return ExecutionRevalidationResult.ineligible(
                        ExecutionRevalidationStatus.INELIGIBLE_APPROVAL_POLICY,
                        List.of("Action request does not have an active APPROVED decision."),
                        null,
                        now
                );
            }
            if (!approvalPolicy.isApproverDistinctFromRequester(
                    request.getRequestedByUserId(),
                    request.getDecidedByUserId())) {
                return ExecutionRevalidationResult.ineligible(
                        ExecutionRevalidationStatus.INELIGIBLE_APPROVAL_POLICY,
                        List.of("Requester and approver must be distinct users."),
                        null,
                        now
                );
            }
            if (deciderRole == null
                    || currentRequirement.minimumApproverRole() == null
                    || !deciderRole.hasAtLeast(currentRequirement.minimumApproverRole())) {
                return ExecutionRevalidationResult.ineligible(
                        ExecutionRevalidationStatus.INELIGIBLE_APPROVAL_POLICY,
                        List.of("Persisted approval no longer satisfies current minimum approver role policy."),
                        null,
                        now
                );
            }
        }

        InfrastructureActionApprovalDecision decision = request.isApprovalRequired() || currentRequirement.approvalRequired()
                ? new InfrastructureActionApprovalDecision(
                        request.getApprovalStatus(),
                        request.getDecidedByUserId(),
                        deciderRole,
                        request.getDecisionReason(),
                        request.getDecidedAt(),
                        request.getExpiresAt()
                )
                : null;

        InfrastructureActionApprovalPolicy.ServerSideExecutionContext executionContext =
                new InfrastructureActionApprovalPolicy.ServerSideExecutionContext(
                        actorAuthenticated,
                        actorOrganizationMember,
                        actorUserId,
                        actorRole,
                        true,
                        descriptor,
                        request.getPlanStatus(),
                        request.getRequestedByUserId(),
                        decision,
                        true,
                        now
                );
        if (!approvalPolicy.isExecutionAuthorized(executionContext)) {
            return ExecutionRevalidationResult.ineligible(
                    ExecutionRevalidationStatus.INELIGIBLE_APPROVAL_POLICY,
                    List.of("Current actor or approval context does not satisfy execution authorization policy."),
                    null,
                    now
            );
        }

        // 5. Cloud connection ownership, provider & status
        if (connection == null
                || !snapshot.organizationId().equals(connection.getOrganizationId())
                || !snapshot.cloudConnectionId().equals(connection.getId())) {
            return ExecutionRevalidationResult.ineligible(
                    ExecutionRevalidationStatus.INELIGIBLE_CONNECTION,
                    List.of("Cloud connection is missing or does not belong to snapshot organization."),
                    null,
                    now
            );
        }
        if (!"AWS".equalsIgnoreCase(safeTrim(connection.getProvider()))
                || !"ACTIVE".equalsIgnoreCase(safeTrim(connection.getStatus()))) {
            return ExecutionRevalidationResult.ineligible(
                    ExecutionRevalidationStatus.INELIGIBLE_CONNECTION,
                    List.of("Cloud connection must be an ACTIVE AWS connection."),
                    null,
                    now
            );
        }

        // 6. Target resource identity & connection-scoped inventory presence
        if (targetResource == null
                || !snapshot.cloudConnectionId().equals(targetResource.getCloudConnectionId())
                || !snapshot.targetResourceId().equals(targetResource.getId())
                || !snapshot.targetExternalResourceId().equals(targetResource.getExternalResourceId())
                || !snapshot.targetResourceType().equalsIgnoreCase(safeTrim(targetResource.getResourceType()))) {
            return ExecutionRevalidationResult.ineligible(
                    ExecutionRevalidationStatus.INELIGIBLE_TARGET,
                    List.of("Target resource is missing or does not match immutable snapshot identity."),
                    null,
                    now
            );
        }
        boolean presentInInventory = connectionResources != null && connectionResources.stream()
                .anyMatch(r -> r != null
                        && snapshot.targetResourceId().equals(r.getId())
                        && snapshot.cloudConnectionId().equals(r.getCloudConnectionId()));
        if (!presentInInventory) {
            return ExecutionRevalidationResult.ineligible(
                    ExecutionRevalidationStatus.INELIGIBLE_TARGET,
                    List.of("Target resource is not present in connection-scoped inventory."),
                    null,
                    now
            );
        }

        // 7. Inventory freshness & target lifecycle
        OffsetDateTime lastSync = connection.getLastSuccessfulSyncAt();
        String syncStatus = safeTrim(connection.getSyncStatus()).toUpperCase(Locale.ROOT);
        if (lastSync == null
                || lastSync.isAfter(now)
                || Duration.between(lastSync, now).compareTo(StaleInventoryRule.DEFAULT_STALE_THRESHOLD) > 0
                || "FAILED".equals(syncStatus)
                || "RUNNING".equals(syncStatus)
                || "NEVER_SYNCED".equals(syncStatus)) {
            return ExecutionRevalidationResult.ineligible(
                    ExecutionRevalidationStatus.INELIGIBLE_INVENTORY,
                    List.of("Cloud inventory sync is missing, in progress, failed, future-dated, or older than 24 hours."),
                    null,
                    now
            );
        }
        if (!"ACTIVE".equalsIgnoreCase(safeTrim(targetResource.getLifecycleStatus()))) {
            return ExecutionRevalidationResult.ineligible(
                    ExecutionRevalidationStatus.INELIGIBLE_INVENTORY,
                    List.of("Target resource lifecycleStatus is not ACTIVE in current inventory."),
                    null,
                    now
            );
        }

        // 8. Re-run deterministic dry-run preconditions using immutable snapshot parameters
        InfrastructureActionDryRunRequest snapshotRequest = new InfrastructureActionDryRunRequest(
                snapshot.actionType().name(),
                snapshot.targetResourceId(),
                null,
                snapshot.approvedParameters()
        );
        InfrastructureActionPlanResponse revalidatedPlan = dryRunEngine.buildDryRunPlan(
                snapshot.organizationId(),
                connection,
                targetResource,
                descriptor,
                snapshotRequest,
                connectionResources,
                connectionRelationships != null ? connectionRelationships : List.of(),
                now
        );

        if (revalidatedPlan.status() != InfrastructureActionStatus.VALIDATED_DRY_RUN) {
            List<String> reasons = new ArrayList<>();
            if (revalidatedPlan.validationErrors() != null) {
                reasons.addAll(revalidatedPlan.validationErrors());
            }
            if (revalidatedPlan.preconditions() != null) {
                for (ActionPrecondition pre : revalidatedPlan.preconditions()) {
                    if (pre.blocksExecution() && pre.status() != ActionPreconditionStatus.PASSED) {
                        reasons.add(pre.code() + ": " + pre.detail());
                    }
                }
            }
            return ExecutionRevalidationResult.ineligible(
                    ExecutionRevalidationStatus.INELIGIBLE_PRECONDITIONS,
                    reasons,
                    revalidatedPlan,
                    now
            );
        }

        return ExecutionRevalidationResult.eligible(revalidatedPlan, now);
    }

    private String safeTrim(String value) {
        return value == null ? "" : value.trim();
    }
}
