package com.infraxen.cloud.actions;

import com.infraxen.cloud.actions.ReconciliationEvidence.ReconciliationOutcome;
import com.infraxen.cloud.entity.CloudConnection;
import com.infraxen.cloud.entity.InfrastructureActionExecution;

import java.time.OffsetDateTime;
import java.util.Objects;
import java.util.UUID;

/**
 * Server-generated, provenance-bound AWS reconciliation evidence produced exclusively by
 * {@link AwsExecutionOutcomeVerifier}. Uses a {@code final} class with a {@code private}
 * constructor and package-private factory so no external package can construct instances.
 */
public final class TrustedAwsReconciliationEvidence {

    private final ReconciliationOutcome outcome;
    private final UUID executionId;
    private final UUID organizationId;
    private final UUID cloudConnectionId;
    private final String targetInstanceId;
    private final String awsAccountId;
    private final String awsRegion;
    private final String observedEc2State;
    private final OffsetDateTime verifiedAt;
    private final String awsRequestId;
    private final String verificationSource;
    private final String verifiedSnapshotDigest;
    private final String failureCode;
    private final String summary;

    private TrustedAwsReconciliationEvidence(
            ReconciliationOutcome outcome,
            UUID executionId,
            UUID organizationId,
            UUID cloudConnectionId,
            String targetInstanceId,
            String awsAccountId,
            String awsRegion,
            String observedEc2State,
            OffsetDateTime verifiedAt,
            String awsRequestId,
            String verificationSource,
            String verifiedSnapshotDigest,
            String failureCode,
            String summary) {
        this.outcome = outcome;
        this.executionId = executionId;
        this.organizationId = organizationId;
        this.cloudConnectionId = cloudConnectionId;
        this.targetInstanceId = targetInstanceId;
        this.awsAccountId = awsAccountId;
        this.awsRegion = awsRegion;
        this.observedEc2State = observedEc2State;
        this.verifiedAt = verifiedAt;
        this.awsRequestId = awsRequestId;
        this.verificationSource = verificationSource;
        this.verifiedSnapshotDigest = verifiedSnapshotDigest;
        this.failureCode = failureCode;
        this.summary = summary;
    }

    /**
     * Package-private factory so only {@link AwsExecutionOutcomeVerifier} in
     * {@code com.infraxen.cloud.actions} can construct trusted AWS verification evidence.
     */
    static TrustedAwsReconciliationEvidence verified(
            ReconciliationOutcome outcome,
            UUID executionId,
            UUID organizationId,
            UUID cloudConnectionId,
            String targetInstanceId,
            String awsAccountId,
            String awsRegion,
            String observedEc2State,
            OffsetDateTime verifiedAt,
            String awsRequestId,
            String verificationSource,
            String verifiedSnapshotDigest,
            String failureCode,
            String summary) {
        return new TrustedAwsReconciliationEvidence(
                outcome,
                executionId,
                organizationId,
                cloudConnectionId,
                targetInstanceId,
                awsAccountId,
                awsRegion,
                observedEc2State,
                verifiedAt,
                awsRequestId,
                verificationSource,
                verifiedSnapshotDigest,
                failureCode,
                summary
        );
    }

    public ReconciliationOutcome outcome() {
        return outcome;
    }

    public UUID executionId() {
        return executionId;
    }

    public UUID organizationId() {
        return organizationId;
    }

    public UUID cloudConnectionId() {
        return cloudConnectionId;
    }

    public String targetInstanceId() {
        return targetInstanceId;
    }

    public String awsAccountId() {
        return awsAccountId;
    }

    public String awsRegion() {
        return awsRegion;
    }

    public String observedEc2State() {
        return observedEc2State;
    }

    public OffsetDateTime verifiedAt() {
        return verifiedAt;
    }

    public String awsRequestId() {
        return awsRequestId;
    }

    public String verificationSource() {
        return verificationSource;
    }

    public String verifiedSnapshotDigest() {
        return verifiedSnapshotDigest;
    }

    public String failureCode() {
        return failureCode;
    }

    public String summary() {
        return summary;
    }

    public boolean matchesTarget(
            InfrastructureActionExecution execution,
            CloudConnection connection,
            InfrastructureActionExecutionSnapshot snapshot) {
        if (execution == null || connection == null || snapshot == null) {
            return false;
        }
        if (verifiedAt == null || verificationSource == null || verificationSource.isBlank()) {
            return false;
        }
        if (observedEc2State == null || observedEc2State.isBlank()) {
            return false;
        }
        return Objects.equals(executionId, execution.getId())
                && Objects.equals(organizationId, execution.getOrganizationId())
                && Objects.equals(organizationId, connection.getOrganizationId())
                && Objects.equals(cloudConnectionId, execution.getCloudConnectionId())
                && Objects.equals(cloudConnectionId, connection.getId())
                && Objects.equals(targetInstanceId, execution.getTargetExternalResourceId())
                && Objects.equals(targetInstanceId, snapshot.targetExternalResourceId())
                && Objects.equals(awsAccountId, execution.getAwsAccountId())
                && Objects.equals(awsAccountId, connection.getAccountId())
                && Objects.equals(awsRegion, execution.getAwsRegion())
                && Objects.equals(awsRegion, connection.getRegion())
                && Objects.equals(verifiedSnapshotDigest, execution.getSnapshotDigest())
                && Objects.equals(verifiedSnapshotDigest, snapshot.canonicalDigest());
    }
}
