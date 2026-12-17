package com.infraxen.cloud.actions;

import com.infraxen.cloud.entity.CloudConnection;
import com.infraxen.cloud.entity.InfrastructureActionRequest;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.OffsetDateTime;
import java.util.Collections;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.UUID;

/**
 * Immutable server-side snapshot binding an approved {@link InfrastructureActionRequest}
 * to its exact organization, cloud connection, action type, target identity, and sanitized
 * parameters. Never constructed from client-submitted plan payloads.
 */
public record InfrastructureActionExecutionSnapshot(
        int snapshotVersion,
        UUID organizationId,
        UUID cloudConnectionId,
        UUID actionRequestId,
        InfrastructureActionType actionType,
        UUID targetResourceId,
        String targetExternalResourceId,
        String targetResourceType,
        Map<String, Object> approvedParameters,
        UUID requestedByUserId,
        UUID approvedByUserId,
        OffsetDateTime approvedAt,
        OffsetDateTime requestExpiresAt,
        OffsetDateTime inventorySyncedAt,
        String canonicalDigest,
        OffsetDateTime snapshotCreatedAt
) {
    public static final int CURRENT_VERSION = 1;

    public InfrastructureActionExecutionSnapshot {
        if (snapshotVersion <= 0) {
            throw new IllegalArgumentException("snapshotVersion must be positive");
        }
        Objects.requireNonNull(organizationId, "organizationId is required");
        Objects.requireNonNull(cloudConnectionId, "cloudConnectionId is required");
        Objects.requireNonNull(actionRequestId, "actionRequestId is required");
        Objects.requireNonNull(actionType, "actionType is required");
        Objects.requireNonNull(targetResourceId, "targetResourceId is required");
        if (targetExternalResourceId == null || targetExternalResourceId.isBlank()) {
            throw new IllegalArgumentException("targetExternalResourceId is required");
        }
        if (targetResourceType == null || targetResourceType.isBlank()) {
            throw new IllegalArgumentException("targetResourceType is required");
        }
        Objects.requireNonNull(requestedByUserId, "requestedByUserId is required");
        if (canonicalDigest == null || canonicalDigest.isBlank()) {
            throw new IllegalArgumentException("canonicalDigest is required");
        }
        Objects.requireNonNull(snapshotCreatedAt, "snapshotCreatedAt is required");
        approvedParameters = freezeParameters(approvedParameters);
    }

    public static InfrastructureActionExecutionSnapshot fromPersistedRequest(
            InfrastructureActionRequest request,
            InfrastructureActionDescriptor descriptor,
            InfrastructureActionParameterSanitizer sanitizer,
            CloudConnection connection,
            OffsetDateTime createdAt) {

        if (request == null || request.getId() == null) {
            throw new IllegalStateException("Persisted action request with ID is required");
        }
        if (descriptor == null || descriptor.actionType() == null) {
            throw new IllegalStateException("Registered action descriptor is required");
        }
        if (sanitizer == null) {
            throw new IllegalStateException("Parameter sanitizer is required");
        }
        if (request.getOrganizationId() == null || request.getCloudConnectionId() == null) {
            throw new IllegalStateException("Persisted action request is missing organization or connection scope");
        }
        if (request.getTargetResourceId() == null
                || request.getTargetExternalResourceId() == null
                || request.getTargetExternalResourceId().isBlank()
                || request.getTargetResourceType() == null
                || request.getTargetResourceType().isBlank()) {
            throw new IllegalStateException("Persisted action request is missing target resource identity");
        }
        if (request.getActionType() != descriptor.actionType()) {
            throw new IllegalStateException("Action descriptor mismatch for persisted request");
        }
        if (!descriptor.expectedResourceType().equalsIgnoreCase(request.getTargetResourceType())) {
            throw new IllegalStateException("Persisted target resource type does not match action descriptor");
        }
        if (request.getRequestedByUserId() == null) {
            throw new IllegalStateException("Persisted action request is missing requester identity");
        }
        if (request.getLifecycleStatus() != InfrastructureActionLifecycleStatus.PLANNED) {
            throw new IllegalStateException("Cannot create execution snapshot from lifecycleStatus "
                    + request.getLifecycleStatus());
        }
        if (request.isApprovalRequired()) {
            if (request.getApprovalStatus() != InfrastructureActionApprovalStatus.APPROVED
                    || request.getDecidedByUserId() == null
                    || request.getDecidedAt() == null) {
                throw new IllegalStateException("Cannot create execution snapshot without persisted approval decision");
            }
        }
        if (connection != null) {
            if (!request.getOrganizationId().equals(connection.getOrganizationId())
                    || !request.getCloudConnectionId().equals(connection.getId())) {
                throw new IllegalStateException("Connection does not match persisted action request tenant scope");
            }
        }

        Map<String, Object> sanitized = sanitizer.sanitizeActionParameters(
                descriptor,
                request.getSanitizedParameters()
        );
        List<String> requiredKeys = descriptor.requiredParameterKeys() == null
                ? List.of()
                : descriptor.requiredParameterKeys();
        for (String requiredKey : requiredKeys) {
            Object val = sanitized.get(requiredKey);
            if (val == null || val.toString().isBlank()) {
                throw new IllegalStateException("Persisted action request is missing required parameter: " + requiredKey);
            }
        }

        Map<String, Object> frozenParams = freezeParameters(sanitized);
        OffsetDateTime timestamp = createdAt != null ? createdAt : OffsetDateTime.now();
        String digest = computeDigest(
                CURRENT_VERSION,
                request.getOrganizationId(),
                request.getCloudConnectionId(),
                request.getId(),
                request.getActionType(),
                request.getTargetResourceId(),
                request.getTargetExternalResourceId(),
                request.getTargetResourceType(),
                frozenParams
        );

        return new InfrastructureActionExecutionSnapshot(
                CURRENT_VERSION,
                request.getOrganizationId(),
                request.getCloudConnectionId(),
                request.getId(),
                request.getActionType(),
                request.getTargetResourceId(),
                request.getTargetExternalResourceId(),
                request.getTargetResourceType(),
                frozenParams,
                request.getRequestedByUserId(),
                request.getDecidedByUserId(),
                request.getDecidedAt(),
                request.getExpiresAt(),
                connection != null ? connection.getLastSuccessfulSyncAt() : null,
                digest,
                timestamp
        );
    }

    public boolean matchesIntegrityDigest() {
        String expected = computeDigest(
                snapshotVersion,
                organizationId,
                cloudConnectionId,
                actionRequestId,
                actionType,
                targetResourceId,
                targetExternalResourceId,
                targetResourceType,
                approvedParameters
        );
        return MessageDigest.isEqual(
                expected.getBytes(StandardCharsets.UTF_8),
                canonicalDigest.getBytes(StandardCharsets.UTF_8)
        );
    }

    private static Map<String, Object> freezeParameters(Map<String, Object> input) {
        if (input == null || input.isEmpty()) {
            return Map.of();
        }
        TreeMap<String, Object> sorted = new TreeMap<>();
        for (Map.Entry<String, Object> entry : input.entrySet()) {
            if (entry.getKey() == null) {
                continue;
            }
            Object val = entry.getValue();
            if (val instanceof String || val instanceof Number || val instanceof Boolean) {
                sorted.put(entry.getKey(), val);
            } else if (val != null) {
                throw new IllegalArgumentException(
                        "Unsupported non-scalar parameter value for key: " + entry.getKey()
                );
            }
        }
        return Collections.unmodifiableMap(sorted);
    }

    private static String computeDigest(
            int version,
            UUID organizationId,
            UUID cloudConnectionId,
            UUID actionRequestId,
            InfrastructureActionType actionType,
            UUID targetResourceId,
            String targetExternalResourceId,
            String targetResourceType,
            Map<String, Object> params) {

        StringBuilder canonical = new StringBuilder();
        canonical.append("v=").append(version)
                .append("|org=").append(organizationId)
                .append("|conn=").append(cloudConnectionId)
                .append("|req=").append(actionRequestId)
                .append("|action=").append(actionType.name())
                .append("|resId=").append(targetResourceId)
                .append("|extId=").append(targetExternalResourceId)
                .append("|resType=").append(targetResourceType)
                .append("|params={");
        params.forEach((k, v) -> canonical.append(k).append('=').append(v).append(';'));
        canonical.append('}');

        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] hash = md.digest(canonical.toString().getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 unavailable", ex);
        }
    }
}
