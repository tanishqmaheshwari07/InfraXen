package com.infraxen.cloud.actions;

import com.infraxen.cloud.dto.InfrastructureActionDryRunRequest;
import com.infraxen.cloud.dto.InfrastructureActionPlanResponse;
import com.infraxen.cloud.dto.InfrastructureActionPlanResponse.ActionImpactContext;
import com.infraxen.cloud.dto.InfrastructureActionPlanResponse.ActionImpactedResource;
import com.infraxen.cloud.dto.InfrastructureActionPlanResponse.ActionPrecondition;
import com.infraxen.cloud.dto.InfrastructureActionPlanResponse.ActionRisk;
import com.infraxen.cloud.dto.RemediationImpactResponse;
import com.infraxen.cloud.dto.RemediationImpactResponse.ImpactedResourceItem;
import com.infraxen.cloud.dto.RemediationImpactResponse.RelationshipHop;
import com.infraxen.cloud.entity.CloudConnection;
import com.infraxen.cloud.entity.CloudResource;
import com.infraxen.cloud.entity.CloudResourceRelationship;
import com.infraxen.cloud.findings.rules.StaleInventoryRule;
import com.infraxen.cloud.remediation.AnalysisCompleteness;
import com.infraxen.cloud.remediation.ChangeImpactAnalyzer;
import com.infraxen.cloud.remediation.ImpactLevel;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

@Component
public class InfrastructureActionDryRunEngine {

    public static final String NO_CHANGES_NOTICE =
            "Dry-run only: no AWS API calls, infrastructure mutations, or database writes were performed.";

    static final int MAX_PARAM_DEPTH = 4;
    static final int MAX_PARAM_ENTRIES = 32;
    static final int MAX_PARAM_STRING_LENGTH = 256;

    private static final Pattern IPV4_PATTERN =
            Pattern.compile("^(\\d{1,3})\\.(\\d{1,3})\\.(\\d{1,3})\\.(\\d{1,3})$");
    private static final Pattern IPV6_CHARS_PATTERN = Pattern.compile("^[0-9a-fA-F:]+$");
    private static final Pattern DIGITS_PATTERN = Pattern.compile("^\\d+$");

    private static final Set<String> FORBIDDEN_PARAMETER_KEYS = Set.of(
            "awsaccesskeyid",
            "awssecretaccesskey",
            "secretaccesskey",
            "sessiontoken",
            "credentials",
            "rolearn",
            "command",
            "script",
            "shell",
            "cli",
            "terraform",
            "payload",
            "execute"
    );

    private final InfrastructureActionApprovalPolicy approvalPolicy;
    private final ChangeImpactAnalyzer changeImpactAnalyzer;

    public InfrastructureActionDryRunEngine() {
        this(new InfrastructureActionApprovalPolicy(), new ChangeImpactAnalyzer());
    }

    public InfrastructureActionDryRunEngine(InfrastructureActionApprovalPolicy approvalPolicy) {
        this(approvalPolicy, new ChangeImpactAnalyzer());
    }

    @Autowired
    public InfrastructureActionDryRunEngine(
            InfrastructureActionApprovalPolicy approvalPolicy,
            ChangeImpactAnalyzer changeImpactAnalyzer) {
        this.approvalPolicy = approvalPolicy != null ? approvalPolicy : new InfrastructureActionApprovalPolicy();
        this.changeImpactAnalyzer = changeImpactAnalyzer != null ? changeImpactAnalyzer : new ChangeImpactAnalyzer();
    }

    public InfrastructureActionPlanResponse buildDryRunPlan(
            UUID organizationId,
            CloudConnection connection,
            CloudResource targetResource,
            InfrastructureActionDescriptor descriptor,
            InfrastructureActionDryRunRequest request,
            int connectedRelationshipCount,
            OffsetDateTime generatedAt) {
        return buildDryRunPlan(
                organizationId,
                connection,
                targetResource,
                descriptor,
                request,
                targetResource == null ? List.of() : List.of(targetResource),
                List.of(),
                connectedRelationshipCount,
                generatedAt
        );
    }

    public InfrastructureActionPlanResponse buildDryRunPlan(
            UUID organizationId,
            CloudConnection connection,
            CloudResource targetResource,
            InfrastructureActionDescriptor descriptor,
            InfrastructureActionDryRunRequest request,
            List<CloudResource> connectionResources,
            List<CloudResourceRelationship> connectionRelationships,
            OffsetDateTime generatedAt) {
        int connectedCount = countDirectRelationships(
                organizationId,
                connection == null ? null : connection.getId(),
                targetResource == null ? null : targetResource.getId(),
                connectionRelationships
        );
        return buildDryRunPlan(
                organizationId,
                connection,
                targetResource,
                descriptor,
                request,
                connectionResources,
                connectionRelationships,
                connectedCount,
                generatedAt
        );
    }

    private InfrastructureActionPlanResponse buildDryRunPlan(
            UUID organizationId,
            CloudConnection connection,
            CloudResource targetResource,
            InfrastructureActionDescriptor descriptor,
            InfrastructureActionDryRunRequest request,
            List<CloudResource> connectionResources,
            List<CloudResourceRelationship> connectionRelationships,
            int connectedRelationshipCount,
            OffsetDateTime generatedAt) {

        if (organizationId == null || connection == null || targetResource == null
                || descriptor == null || request == null) {
            throw new IllegalArgumentException("Dry-run planning inputs must not be null");
        }
        if (!organizationId.equals(connection.getOrganizationId())
                || !connection.getId().equals(targetResource.getCloudConnectionId())) {
            throw new IllegalArgumentException("Tenant or connection boundary mismatch");
        }

        OffsetDateTime timestamp = generatedAt != null ? generatedAt : OffsetDateTime.now();
        UUID planId = UUID.randomUUID();

        List<ActionPrecondition> preconditions = new ArrayList<>();
        List<String> proposedChanges = new ArrayList<>();
        List<ActionRisk> risks = new ArrayList<>();
        List<String> warnings = new ArrayList<>();
        List<String> validationErrors = new ArrayList<>();

        Map<String, Object> params = request.parameters() == null ? Map.of() : request.parameters();
        validateParameters(params, descriptor.allowedParameterKeys(), validationErrors);

        String actualResourceType = safeUpper(targetResource.getResourceType());
        boolean typeMatches = descriptor.expectedResourceType().equals(actualResourceType);
        preconditions.add(new ActionPrecondition(
                "RESOURCE_TYPE_MATCH",
                "Target resource type must match " + descriptor.expectedResourceType(),
                typeMatches ? ActionPreconditionStatus.PASSED : ActionPreconditionStatus.FAILED,
                typeMatches,
                true,
                "Actual resource type: " + (actualResourceType.isBlank() ? "UNKNOWN" : actualResourceType),
                Map.of("expectedType", descriptor.expectedResourceType(), "actualType", actualResourceType)
        ));
        if (!typeMatches) {
            validationErrors.add("Action " + descriptor.actionType().name()
                    + " requires target resource type " + descriptor.expectedResourceType()
                    + ", but resource is " + (actualResourceType.isBlank() ? "UNKNOWN" : actualResourceType) + ".");
        }

        String lifecycle = safeUpper(targetResource.getLifecycleStatus());
        boolean isDeleted = "DELETED".equals(lifecycle);
        boolean isStale = "STALE".equals(lifecycle);
        boolean isActive = "ACTIVE".equals(lifecycle);

        preconditions.add(new ActionPrecondition(
                "INVENTORY_NOT_DELETED",
                "Target resource must be ACTIVE in discovered inventory (not DELETED, STALE, or unknown)",
                isActive ? ActionPreconditionStatus.PASSED : (isDeleted ? ActionPreconditionStatus.FAILED : ActionPreconditionStatus.UNKNOWN),
                isActive,
                true,
                "Current lifecycleStatus: " + (lifecycle.isBlank() ? "UNKNOWN" : lifecycle),
                Map.of("lifecycleStatus", lifecycle.isBlank() ? "UNKNOWN" : lifecycle)
        ));

        boolean syncFresh = evaluateConnectionSyncPrecondition(connection, timestamp, preconditions, warnings);

        if (isStale) {
            warnings.add("Target resource lifecycleStatus is STALE; persisted metadata may not reflect current AWS state. Run a fresh discovery sync before planning real changes.");
        } else if (!isActive && !isDeleted) {
            warnings.add("Target resource lifecycleStatus is " + (lifecycle.isBlank() ? "UNKNOWN" : lifecycle)
                    + "; verify live AWS state before acting.");
        }

        boolean hasPersistedEbsAttachment = hasPersistedAttachmentRelationship(
                organizationId,
                connection.getId(),
                targetResource.getId(),
                connectionRelationships
        );

        if (typeMatches) {
            evaluateActionSpecificPlan(
                    descriptor,
                    targetResource,
                    params,
                    connectedRelationshipCount,
                    hasPersistedEbsAttachment,
                    preconditions,
                    proposedChanges,
                    risks,
                    warnings,
                    validationErrors
            );
        }

        InfrastructureActionApprovalRequirement approvalRequirement = approvalPolicy.evaluate(descriptor);

        if (descriptor.destructive()) {
            warnings.add("Destructive operation: permanent resource or data loss is possible if executed in AWS without backups.");
        }
        if (descriptor.disruptive()) {
            warnings.add("Disruptive operation: active workloads, storage attachments, or network traffic may be interrupted.");
        }
        if (descriptor.securitySensitive()) {
            warnings.add("Security-sensitive operation: network exposure or runtime access posture would change if applied in AWS.");
        }
        if (approvalRequirement.approvalRequired()) {
            warnings.add("Future execution of this action type requires " + descriptor.requiredApprovalRole()
                    + " approval; execution is disabled in InfraXen.");
        }

        ActionImpactContext impactContext;
        if (!validationErrors.isEmpty()) {
            impactContext = unavailableImpactContext("Dry-run validation failed; change impact traversal was not executed.");
        } else {
            impactContext = computeImpactContext(
                    organizationId,
                    connection,
                    targetResource,
                    connectionResources,
                    connectionRelationships,
                    syncFresh,
                    timestamp,
                    risks,
                    warnings
            );
        }

        boolean hasBlockingFailure = preconditions.stream()
                .anyMatch(p -> p.blocksExecution() && p.status() != ActionPreconditionStatus.PASSED);

        InfrastructureActionStatus status;
        if (!validationErrors.isEmpty()) {
            status = InfrastructureActionStatus.INVALID_REQUEST;
            proposedChanges.clear();
        } else if (hasBlockingFailure) {
            status = InfrastructureActionStatus.PRECONDITION_FAILED;
        } else {
            status = InfrastructureActionStatus.VALIDATED_DRY_RUN;
        }

        String targetDisplay = targetResource.getResourceName() != null && !targetResource.getResourceName().isBlank()
                ? targetResource.getResourceName() + " (" + targetResource.getExternalResourceId() + ")"
                : targetResource.getExternalResourceId();
        String summary = descriptor.summaryTemplate() + " " + targetDisplay + " [DRY-RUN ONLY]";

        return new InfrastructureActionPlanResponse(
                planId,
                organizationId,
                connection.getId(),
                targetResource.getId(),
                targetResource.getExternalResourceId(),
                targetResource.getResourceName(),
                actualResourceType,
                descriptor.actionType(),
                status,
                true,
                false,
                approvalRequirement.approvalRequired(),
                descriptor.requiredApprovalRole(),
                approvalRequirement.approvalRequired(),
                approvalRequirement.approvalStatus(),
                approvalRequirement.approvalReason(),
                descriptor.destructive(),
                descriptor.disruptive(),
                descriptor.securitySensitive(),
                summary,
                NO_CHANGES_NOTICE,
                List.copyOf(preconditions),
                List.copyOf(proposedChanges),
                List.copyOf(risks),
                List.copyOf(warnings),
                List.copyOf(validationErrors),
                impactContext,
                timestamp
        );
    }

    private boolean evaluateConnectionSyncPrecondition(
            CloudConnection connection,
            OffsetDateTime evaluatedAt,
            List<ActionPrecondition> preconditions,
            List<String> warnings) {
        String syncStatus = safeUpper(connection.getSyncStatus());
        OffsetDateTime lastSuccess = connection.getLastSuccessfulSyncAt();

        if ("FAILED".equals(syncStatus)) {
            preconditions.add(new ActionPrecondition(
                    "INVENTORY_SYNC_CURRENT",
                    "Latest cloud discovery sync should succeed within 24 hours",
                    ActionPreconditionStatus.FAILED,
                    false,
                    true,
                    "Latest connection sync failed; inventory freshness cannot be confirmed.",
                    Map.of("syncStatus", syncStatus)
            ));
            warnings.add("Latest cloud discovery sync status is FAILED; persisted resources and relationships may be incomplete.");
            return false;
        }

        if ("SUCCESS".equals(syncStatus)) {
            if (lastSuccess == null) {
                preconditions.add(new ActionPrecondition(
                        "INVENTORY_SYNC_CURRENT",
                        "Latest cloud discovery sync should succeed within 24 hours",
                        ActionPreconditionStatus.UNKNOWN,
                        false,
                        true,
                        "Connection syncStatus is SUCCESS, but lastSuccessfulSyncAt timestamp is missing.",
                        Map.of("syncStatus", syncStatus)
                ));
                warnings.add("Connection syncStatus is SUCCESS without a lastSuccessfulSyncAt timestamp; inventory freshness cannot be verified.");
                return false;
            }
            if (lastSuccess.isAfter(evaluatedAt)) {
                preconditions.add(new ActionPrecondition(
                        "INVENTORY_SYNC_CURRENT",
                        "Latest cloud discovery sync should succeed within 24 hours",
                        ActionPreconditionStatus.UNKNOWN,
                        false,
                        true,
                        "Connection lastSuccessfulSyncAt timestamp is in the future; inventory freshness cannot be verified.",
                        Map.of("syncStatus", syncStatus, "lastSuccessfulSyncAt", lastSuccess.toString())
                ));
                warnings.add("Connection lastSuccessfulSyncAt timestamp is in the future; inventory freshness cannot be trusted.");
                return false;
            }
            Duration age = Duration.between(lastSuccess, evaluatedAt);
            if (age.compareTo(StaleInventoryRule.DEFAULT_STALE_THRESHOLD) > 0) {
                preconditions.add(new ActionPrecondition(
                        "INVENTORY_SYNC_CURRENT",
                        "Latest cloud discovery sync should succeed within 24 hours",
                        ActionPreconditionStatus.UNKNOWN,
                        false,
                        true,
                        "Latest successful sync is older than 24 hours; inventory may be stale.",
                        Map.of("syncStatus", syncStatus, "lastSuccessfulSyncAt", lastSuccess.toString())
                ));
                warnings.add("Latest successful cloud discovery sync is older than 24 hours; run a fresh sync before relying on this plan.");
                return false;
            }

            preconditions.add(new ActionPrecondition(
                    "INVENTORY_SYNC_CURRENT",
                    "Latest cloud discovery sync succeeded within 24 hours",
                    ActionPreconditionStatus.PASSED,
                    true,
                    false,
                    "Latest connection sync status is SUCCESS.",
                    Map.of("syncStatus", syncStatus, "lastSuccessfulSyncAt", lastSuccess.toString())
            ));
            return true;
        }

        String displaySync = syncStatus.isBlank() ? "UNKNOWN" : syncStatus;
        preconditions.add(new ActionPrecondition(
                "INVENTORY_SYNC_CURRENT",
                "Latest cloud discovery sync should succeed within 24 hours",
                ActionPreconditionStatus.UNKNOWN,
                false,
                true,
                "Connection sync status is " + displaySync + "; current inventory cannot be confirmed.",
                Map.of("syncStatus", displaySync)
        ));
        warnings.add("Connection sync status is " + displaySync + "; current inventory cannot be confirmed.");
        return false;
    }

    private ActionImpactContext computeImpactContext(
            UUID organizationId,
            CloudConnection connection,
            CloudResource targetResource,
            List<CloudResource> connectionResources,
            List<CloudResourceRelationship> connectionRelationships,
            boolean syncFresh,
            OffsetDateTime timestamp,
            List<ActionRisk> risks,
            List<String> planWarnings) {

        RemediationImpactResponse impact = changeImpactAnalyzer.analyzeResource(
                organizationId,
                connection.getId(),
                targetResource,
                connectionResources,
                connectionRelationships,
                ChangeImpactAnalyzer.DEFAULT_MAX_DEPTH,
                timestamp,
                null,
                null
        );

        List<ActionImpactedResource> affected = new ArrayList<>();
        if (impact.directlyAffectedResources() != null) {
            for (ImpactedResourceItem item : impact.directlyAffectedResources()) {
                affected.add(toImpactedResource(item));
            }
        }
        if (impact.indirectlyAffectedResources() != null) {
            for (ImpactedResourceItem item : impact.indirectlyAffectedResources()) {
                affected.add(toImpactedResource(item));
            }
        }

        AnalysisCompleteness completeness = impact.completeness();
        ImpactLevel impactLevel = impact.impactScope();
        List<String> limitations = new ArrayList<>();

        if (!syncFresh) {
            if (impact.totalPotentiallyAffectedCount() == 0) {
                completeness = AnalysisCompleteness.INCOMPLETE;
                impactLevel = ImpactLevel.UNKNOWN;
                limitations.add("Connection inventory sync is not current; isolated resource impact cannot be confirmed as complete.");
            } else if (completeness == AnalysisCompleteness.COMPLETE) {
                completeness = AnalysisCompleteness.PARTIAL;
                limitations.add("Connection inventory sync is not current; additional dependencies may exist.");
            }
        }
        if (completeness != AnalysisCompleteness.COMPLETE) {
            limitations.add("Impact analysis completeness is " + completeness.name() + ".");
        }
        if (impact.truncated()) {
            limitations.add("Impact traversal was capped at " + ChangeImpactAnalyzer.MAX_AFFECTED_RESOURCES + " resources.");
        }
        if (impact.totalPotentiallyAffectedCount() == 0 && completeness != AnalysisCompleteness.COMPLETE) {
            limitations.add("No persisted graph relationships were resolved for the target resource.");
        }
        limitations.add("Persisted graph relationships estimate potential blast radius and do not guarantee all AWS runtime side effects.");

        if (impactLevel == ImpactLevel.HIGH && impact.totalPotentiallyAffectedCount() > 0) {
            risks.add(new ActionRisk(
                    "HIGH",
                    "BLAST_RADIUS",
                    "Graph impact analysis indicates HIGH potential blast radius across "
                            + impact.totalPotentiallyAffectedCount() + " connected resource(s)."
            ));
        }

        List<String> impactWarnings = impact.warnings() == null ? List.of() : impact.warnings();
        for (String w : impactWarnings) {
            if (!planWarnings.contains(w)) {
                planWarnings.add(w);
            }
        }

        return new ActionImpactContext(
                true,
                completeness == AnalysisCompleteness.COMPLETE,
                impactLevel,
                completeness,
                impact.totalPotentiallyAffectedCount(),
                impact.maxTraversalDepth(),
                impact.truncated(),
                List.copyOf(affected),
                List.copyOf(impactWarnings),
                List.copyOf(limitations)
        );
    }

    private ActionImpactedResource toImpactedResource(ImpactedResourceItem item) {
        List<String> relTypes = item.relationshipPath() == null
                ? List.of()
                : item.relationshipPath().stream()
                .map(RelationshipHop::relationshipType)
                .distinct()
                .toList();
        return new ActionImpactedResource(
                item.resourceId(),
                item.resourceType(),
                item.resourceName(),
                item.externalResourceId(),
                item.lifecycleStatus(),
                item.distance(),
                relTypes
        );
    }

    private ActionImpactContext unavailableImpactContext(String limitation) {
        return new ActionImpactContext(
                false,
                false,
                ImpactLevel.UNKNOWN,
                AnalysisCompleteness.INCOMPLETE,
                0,
                ChangeImpactAnalyzer.DEFAULT_MAX_DEPTH,
                false,
                List.of(),
                List.of(),
                List.of(limitation)
        );
    }

    private int countDirectRelationships(
            UUID organizationId,
            UUID cloudConnectionId,
            UUID targetResourceId,
            List<CloudResourceRelationship> relationships) {
        if (organizationId == null || cloudConnectionId == null || targetResourceId == null || relationships == null) {
            return 0;
        }
        return (int) relationships.stream()
                .filter(rel -> rel != null
                        && organizationId.equals(rel.getOrganizationId())
                        && cloudConnectionId.equals(rel.getCloudConnectionId())
                        && (targetResourceId.equals(rel.getSourceResourceId())
                        || targetResourceId.equals(rel.getTargetResourceId())))
                .count();
    }

    private void validateParameters(
            Map<String, Object> params,
            Set<String> allowedTopLevelKeys,
            List<String> validationErrors) {

        if (params.size() > MAX_PARAM_ENTRIES) {
            validationErrors.add("parameters exceeds maximum allowed entry count (" + MAX_PARAM_ENTRIES + ").");
            return;
        }

        for (Map.Entry<String, Object> entry : params.entrySet()) {
            String key = entry.getKey();
            if (key == null || key.isBlank()) {
                validationErrors.add("parameters must not contain blank keys.");
                continue;
            }
            if (key.length() > MAX_PARAM_STRING_LENGTH) {
                validationErrors.add("Parameter key exceeds maximum allowed length.");
                continue;
            }
            if (isForbiddenKey(key)) {
                validationErrors.add("Unsupported or restricted parameter key supplied: '" + key + "'.");
                continue;
            }
            if (allowedTopLevelKeys == null || !allowedTopLevelKeys.contains(key)) {
                validationErrors.add("Unsupported parameter key supplied: '" + key + "'.");
                continue;
            }

            int[] entryCounter = new int[] { 0 };
            validateNestedValue(entry.getValue(), 1, entryCounter, validationErrors);
        }
    }

    private void validateNestedValue(
            Object value,
            int depth,
            int[] entryCounter,
            List<String> validationErrors) {

        if (value == null) {
            return;
        }
        if (depth > MAX_PARAM_DEPTH) {
            validationErrors.add("parameters exceeds maximum nesting depth (" + MAX_PARAM_DEPTH + ").");
            return;
        }
        if (++entryCounter[0] > MAX_PARAM_ENTRIES) {
            validationErrors.add("parameters exceeds maximum allowed structure size.");
            return;
        }

        if (value instanceof String str) {
            if (str.length() > MAX_PARAM_STRING_LENGTH) {
                validationErrors.add("Parameter string value exceeds maximum allowed length (" + MAX_PARAM_STRING_LENGTH + ").");
            }
            return;
        }

        if (value instanceof Map<?, ?> nestedMap) {
            if (nestedMap.size() > MAX_PARAM_ENTRIES) {
                validationErrors.add("Nested parameter map exceeds maximum allowed entry count.");
                return;
            }
            for (Map.Entry<?, ?> nestedEntry : nestedMap.entrySet()) {
                Object rawKey = nestedEntry.getKey();
                if (rawKey != null) {
                    String keyStr = rawKey.toString();
                    if (keyStr.length() > MAX_PARAM_STRING_LENGTH) {
                        validationErrors.add("Nested parameter key exceeds maximum allowed length.");
                        return;
                    }
                    if (isForbiddenKey(keyStr)) {
                        validationErrors.add("Unsupported or restricted nested parameter key supplied: '" + keyStr + "'.");
                        return;
                    }
                }
                validateNestedValue(nestedEntry.getValue(), depth + 1, entryCounter, validationErrors);
            }
            return;
        }

        if (value instanceof Collection<?> collection) {
            if (collection.size() > MAX_PARAM_ENTRIES) {
                validationErrors.add("Nested parameter list exceeds maximum allowed item count.");
                return;
            }
            for (Object item : collection) {
                validateNestedValue(item, depth + 1, entryCounter, validationErrors);
            }
        }
    }

    private boolean isForbiddenKey(String key) {
        String normalized = key.trim().toLowerCase(Locale.ROOT).replace("_", "").replace("-", "");
        return FORBIDDEN_PARAMETER_KEYS.contains(normalized);
    }

    private boolean hasPersistedAttachmentRelationship(
            UUID organizationId,
            UUID cloudConnectionId,
            UUID targetResourceId,
            List<CloudResourceRelationship> relationships) {
        if (organizationId == null || cloudConnectionId == null || targetResourceId == null || relationships == null) {
            return false;
        }
        return relationships.stream()
                .anyMatch(rel -> rel != null
                        && organizationId.equals(rel.getOrganizationId())
                        && cloudConnectionId.equals(rel.getCloudConnectionId())
                        && "ATTACHED_TO_INSTANCE".equalsIgnoreCase(rel.getRelationshipType())
                        && (targetResourceId.equals(rel.getSourceResourceId())
                        || targetResourceId.equals(rel.getTargetResourceId())));
    }

    private void evaluateActionSpecificPlan(
            InfrastructureActionDescriptor descriptor,
            CloudResource targetResource,
            Map<String, Object> params,
            int connectedRelationshipCount,
            boolean hasPersistedEbsAttachment,
            List<ActionPrecondition> preconditions,
            List<String> proposedChanges,
            List<ActionRisk> risks,
            List<String> warnings,
            List<String> validationErrors) {

        Map<String, Object> details = targetResource.getDetails() == null ? Map.of() : targetResource.getDetails();
        String externalId = targetResource.getExternalResourceId();

        switch (descriptor.actionType()) {
            case STOP_EC2_INSTANCE -> {
                String state = detailStr(details, "state", detailStr(details, "instanceState", safeLower(targetResource.getStatus())));
                boolean blockedState = Set.of("stopped", "stopping", "pending", "terminated", "shutting-down").contains(state);
                boolean stateKnownRunning = "running".equals(state);
                ActionPreconditionStatus status = stateKnownRunning
                        ? ActionPreconditionStatus.PASSED
                        : (blockedState ? ActionPreconditionStatus.FAILED : ActionPreconditionStatus.UNKNOWN);
                preconditions.add(new ActionPrecondition(
                        "EC2_STOPPABLE_STATE",
                        "EC2 instance must be in running state (not stopped, stopping, pending, shutting-down, or terminated)",
                        status,
                        status == ActionPreconditionStatus.PASSED,
                        true,
                        state.isBlank() ? "Instance state unknown in persisted metadata" : "Persisted state: " + state,
                        Map.of("state", state.isBlank() ? "UNKNOWN" : state)
                ));
                if (!stateKnownRunning && !blockedState) {
                    warnings.add("EC2 runtime state could not be confirmed as 'running' from persisted metadata.");
                }
                proposedChanges.add("Would request EC2 instance " + externalId + " in region "
                        + targetResource.getRegion() + " to transition to stopped state (dry-run only).");
                proposedChanges.add("Would halt compute billing while preserving attached EBS volumes.");
                risks.add(new ActionRisk(
                        "HIGH",
                        "AVAILABILITY",
                        "Stopping the EC2 instance interrupts all running services and drops ephemeral instance-store data."
                ));
                risks.add(new ActionRisk(
                        "MEDIUM",
                        "NETWORK",
                        "Auto-assigned public IPv4 address (if not an Elastic IP) will be released upon stop."
                ));
                if (connectedRelationshipCount > 0) {
                    warnings.add("Persisted topology shows " + connectedRelationshipCount
                            + " directly connected resource relationship(s) for " + externalId + ".");
                }
            }
            case START_EC2_INSTANCE -> {
                String state = detailStr(details, "state", detailStr(details, "instanceState", safeLower(targetResource.getStatus())));
                boolean blockedState = Set.of("running", "pending", "stopping", "terminated", "shutting-down").contains(state);
                boolean stateKnownStopped = "stopped".equals(state);
                ActionPreconditionStatus status = stateKnownStopped
                        ? ActionPreconditionStatus.PASSED
                        : (blockedState ? ActionPreconditionStatus.FAILED : ActionPreconditionStatus.UNKNOWN);
                preconditions.add(new ActionPrecondition(
                        "EC2_STARTABLE_STATE",
                        "EC2 instance must be stopped (not running, pending, stopping, shutting-down, or terminated)",
                        status,
                        status == ActionPreconditionStatus.PASSED,
                        true,
                        state.isBlank() ? "Instance state unknown in persisted metadata" : "Persisted state: " + state,
                        Map.of("state", state.isBlank() ? "UNKNOWN" : state)
                ));
                if (!stateKnownStopped && !blockedState) {
                    warnings.add("EC2 runtime state could not be confirmed as 'stopped' from persisted metadata; verify live AWS state before acting.");
                }
                proposedChanges.add("Would request EC2 instance " + externalId + " in region "
                        + targetResource.getRegion() + " to start (dry-run only).");
                proposedChanges.add("Would resume EC2 compute charges and re-enable attached network interfaces.");
                risks.add(new ActionRisk(
                        "MEDIUM",
                        "SECURITY",
                        "Starting the instance re-exposes any attached Security Group ingress rules and public IP paths."
                ));
            }
            case DELETE_EBS_VOLUME -> {
                String state = detailStr(details, "state", safeLower(targetResource.getStatus()));
                Object attachmentsObj = details.get("attachments");
                boolean hasAttachmentsInDetails = attachmentsObj instanceof List<?> list && !list.isEmpty();
                boolean blockedState = Set.of("in-use", "attaching", "deleting", "deleted").contains(state);
                boolean metadataClaimsAvailable = "available".equals(state) && !hasAttachmentsInDetails;
                boolean contradiction = metadataClaimsAvailable && hasPersistedEbsAttachment;
                boolean confirmedAvailable = metadataClaimsAvailable && !hasPersistedEbsAttachment;
                ActionPreconditionStatus status;
                if (blockedState || hasAttachmentsInDetails || hasPersistedEbsAttachment) {
                    status = ActionPreconditionStatus.FAILED;
                } else if (confirmedAvailable) {
                    status = ActionPreconditionStatus.PASSED;
                } else {
                    status = ActionPreconditionStatus.UNKNOWN;
                }

                String detail;
                if (contradiction) {
                    detail = "EBS metadata reports 'available', but persisted topology contains active ATTACHED_TO_INSTANCE relationship(s).";
                } else if (hasAttachmentsInDetails || hasPersistedEbsAttachment) {
                    detail = "Persisted metadata or topology indicates active attachment(s).";
                } else if (blockedState) {
                    detail = "Persisted state: " + state;
                } else if (state.isBlank()) {
                    detail = "Attachment state unconfirmed in persisted metadata; verify in AWS before acting";
                } else {
                    detail = "Persisted state: " + state;
                }

                preconditions.add(new ActionPrecondition(
                        "EBS_VOLUME_UNATTACHED",
                        "EBS volume must be confirmed available and unattached in both metadata and topology before deletion",
                        status,
                        status == ActionPreconditionStatus.PASSED,
                        true,
                        detail,
                        Map.of(
                                "state", state.isBlank() ? "UNKNOWN" : state,
                                "hasAttachments", hasAttachmentsInDetails,
                                "hasPersistedAttachmentEdge", hasPersistedEbsAttachment
                        )
                ));
                if (contradiction) {
                    warnings.add("EBS metadata and persisted topology disagree on attachment state; verify live AWS attachment before acting.");
                } else if (status == ActionPreconditionStatus.UNKNOWN) {
                    warnings.add("EBS volume attachment state is not explicitly confirmed in persisted metadata; verify in AWS before manual action.");
                }
                proposedChanges.add("Would permanently delete EBS volume " + externalId + " in region "
                        + targetResource.getRegion() + " (dry-run only).");
                risks.add(new ActionRisk(
                        "CRITICAL",
                        "DATA_LOSS",
                        "Deleting an EBS volume is irreversible and permanently destroys all data unless a snapshot exists."
                ));
            }
            case MODIFY_SECURITY_GROUP_INGRESS -> {
                String ruleAction = paramStr(params, "ruleAction").toUpperCase(Locale.ROOT);
                String cidr = paramStr(params, "cidr");
                String protocol = paramStr(params, "protocol").toLowerCase(Locale.ROOT);
                String portRange = paramStr(params, "portRange");

                if (ruleAction.isBlank() || !Set.of("ALLOW", "ADD", "REVOKE", "REMOVE", "RESTRICT", "REPLACE").contains(ruleAction)) {
                    validationErrors.add("parameters.ruleAction is required and must be one of ALLOW, ADD, REVOKE, REMOVE, RESTRICT, REPLACE.");
                }
                if (!isValidCidr(cidr)) {
                    validationErrors.add("parameters.cidr must be a valid IPv4 or IPv6 CIDR.");
                }
                if (!isValidProtocol(protocol)) {
                    validationErrors.add("parameters.protocol must be tcp, udp, icmp, -1, or a numeric protocol 0-255.");
                }
                if (!isValidPortRange(portRange)) {
                    validationErrors.add("parameters.portRange must be a valid port (0-65535), range (start-end), or 'all'.");
                }
                if (isValidProtocol(protocol) && isValidPortRange(portRange)) {
                    validateProtocolPortSemantics(protocol, portRange, validationErrors);
                }

                boolean paramsValid = validationErrors.isEmpty();
                preconditions.add(new ActionPrecondition(
                        "INGRESS_PARAMETERS_VALID",
                        "Security group ingress change parameters (ruleAction, cidr, protocol, portRange) must be valid",
                        paramsValid ? ActionPreconditionStatus.PASSED : ActionPreconditionStatus.FAILED,
                        paramsValid,
                        true,
                        paramsValid
                                ? ruleAction + " " + protocol + " ports " + portRange + " for " + cidr
                                : "Missing or invalid ingress rule parameters",
                        Map.of()
                ));

                boolean hasNetworkEdges = connectedRelationshipCount > 0;
                preconditions.add(new ActionPrecondition(
                        "SECURITY_GROUP_NETWORK_CONTEXT",
                        "Security group attachment context in discovered topology",
                        hasNetworkEdges ? ActionPreconditionStatus.PASSED : ActionPreconditionStatus.UNKNOWN,
                        hasNetworkEdges,
                        false,
                        hasNetworkEdges
                                ? connectedRelationshipCount + " persisted topology relationship(s) found"
                                : "No persisted topology relationships found for security group",
                        Map.of("connectedRelationshipCount", connectedRelationshipCount)
                ));

                if (paramsValid) {
                    String scopeDesc = "-1".equals(protocol)
                            ? "all protocols and all ports, CIDR " + cidr
                            : protocol + " ports " + portRange + ", CIDR " + cidr;
                    proposedChanges.add("Would " + ruleAction + " ingress rule on Security Group " + externalId
                            + " (" + scopeDesc + ") (dry-run only).");

                    boolean opensUnrestricted = ("0.0.0.0/0".equals(cidr) || "::/0".equals(cidr))
                            && ("ALLOW".equals(ruleAction) || "ADD".equals(ruleAction));
                    if (opensUnrestricted) {
                        risks.add(new ActionRisk(
                                "CRITICAL",
                                "NETWORK_EXPOSURE",
                                "Allowing unrestricted CIDR (" + cidr + ") exposes attached workloads to public internet scanning and attacks."
                        ));
                        warnings.add("Unrestricted CIDR (" + cidr + ") requested; InfraXen Security Group exposure rules would flag this configuration.");
                    } else {
                        risks.add(new ActionRisk(
                                "MEDIUM",
                                "AVAILABILITY",
                                "Modifying ingress rules may immediately block or alter traffic for all attached workloads."
                        ));
                    }

                    if (connectedRelationshipCount > 0) {
                        warnings.add("Security Group " + externalId + " is linked to " + connectedRelationshipCount
                                + " persisted resource relationship(s) in topology.");
                    }
                }
            }
        }
    }

    private boolean isValidCidr(String cidr) {
        if (cidr == null || cidr.isBlank()) {
            return false;
        }
        int slashIdx = cidr.indexOf('/');
        if (slashIdx <= 0 || slashIdx != cidr.lastIndexOf('/') || slashIdx == cidr.length() - 1) {
            return false;
        }
        String ipPart = cidr.substring(0, slashIdx);
        String prefixPart = cidr.substring(slashIdx + 1);
        if (!DIGITS_PATTERN.matcher(prefixPart).matches()) {
            return false;
        }

        int prefix;
        try {
            prefix = Integer.parseInt(prefixPart);
        } catch (NumberFormatException ex) {
            return false;
        }

        var ipv4Matcher = IPV4_PATTERN.matcher(ipPart);
        if (ipv4Matcher.matches()) {
            if (prefix < 0 || prefix > 32) {
                return false;
            }
            for (int i = 1; i <= 4; i++) {
                int octet = Integer.parseInt(ipv4Matcher.group(i));
                if (octet < 0 || octet > 255) {
                    return false;
                }
            }
            return true;
        }

        if (ipPart.contains(":") && IPV6_CHARS_PATTERN.matcher(ipPart).matches()) {
            if (prefix < 0 || prefix > 128) {
                return false;
            }
            try {
                // Only hex/colon characters are permitted above, so InetAddress will never perform DNS resolution.
                return InetAddress.getByName(ipPart) instanceof Inet6Address;
            } catch (UnknownHostException ex) {
                return false;
            }
        }

        return false;
    }

    private boolean isValidProtocol(String protocol) {
        if (protocol == null || protocol.isBlank()) {
            return false;
        }
        if (Set.of("tcp", "udp", "icmp", "-1").contains(protocol)) {
            return true;
        }
        if (!DIGITS_PATTERN.matcher(protocol).matches()) {
            return false;
        }
        try {
            int numeric = Integer.parseInt(protocol);
            return numeric >= 0 && numeric <= 255;
        } catch (NumberFormatException ex) {
            return false;
        }
    }

    private void validateProtocolPortSemantics(
            String protocol,
            String portRange,
            List<String> validationErrors) {

        boolean isAllPorts = "all".equalsIgnoreCase(portRange);
        if ("-1".equals(protocol)) {
            if (!isAllPorts) {
                validationErrors.add("parameters.portRange must be 'all' when parameters.protocol is '-1' (all protocols).");
            }
            return;
        }
        if (Set.of("icmp", "1", "58").contains(protocol)) {
            if (!isAllPorts) {
                validationErrors.add("parameters.portRange must be 'all' for ICMP protocol (TCP/UDP port ranges are not applicable).");
            }
            return;
        }
        if (!Set.of("tcp", "udp", "6", "17").contains(protocol) && !isAllPorts) {
            validationErrors.add("parameters.portRange must be 'all' for non-TCP/UDP protocol '" + protocol + "'.");
        }
    }

    private boolean isValidPortRange(String portRange) {
        if (portRange == null || portRange.isBlank()) {
            return false;
        }
        if ("all".equalsIgnoreCase(portRange)) {
            return true;
        }
        int dashIdx = portRange.indexOf('-');
        if (dashIdx < 0) {
            if (!DIGITS_PATTERN.matcher(portRange).matches()) {
                return false;
            }
            return parsePort(portRange) >= 0;
        }
        if (dashIdx == 0 || dashIdx == portRange.length() - 1 || slashCountInvalid(portRange, dashIdx)) {
            return false;
        }
        String startStr = portRange.substring(0, dashIdx);
        String endStr = portRange.substring(dashIdx + 1);
        if (!DIGITS_PATTERN.matcher(startStr).matches() || !DIGITS_PATTERN.matcher(endStr).matches()) {
            return false;
        }
        int start = parsePort(startStr);
        int end = parsePort(endStr);
        return start >= 0 && end >= start;
    }

    private boolean slashCountInvalid(String portRange, int dashIdx) {
        return dashIdx != portRange.lastIndexOf('-');
    }

    private int parsePort(String raw) {
        try {
            int port = Integer.parseInt(raw);
            return (port >= 0 && port <= 65535) ? port : -1;
        } catch (NumberFormatException ex) {
            return -1;
        }
    }

    private String detailStr(Map<String, Object> details, String key, String fallback) {
        Object val = details.get(key);
        if (val == null) {
            return fallback;
        }
        String s = val.toString().trim().toLowerCase(Locale.ROOT);
        return s.isEmpty() ? fallback : s;
    }

    private String paramStr(Map<String, Object> params, String key) {
        Object val = params.get(key);
        return val instanceof String s ? s.trim() : (val == null ? "" : val.toString().trim());
    }

    private String safeUpper(String value) {
        return value == null ? "" : value.trim().toUpperCase(Locale.ROOT);
    }

    private String safeLower(String value) {
        return value == null ? "" : value.trim().toLowerCase(Locale.ROOT);
    }
}
