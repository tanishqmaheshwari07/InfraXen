package com.infraxen.cloud.actions;

import com.infraxen.cloud.actions.ReconciliationEvidence.ReconciliationOutcome;
import com.infraxen.cloud.entity.CloudConnection;
import com.infraxen.cloud.entity.InfrastructureActionExecution;
import com.infraxen.cloud.entity.InfrastructureActionRequest;
import com.infraxen.organization.entity.OrganizationRole;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.auth.credentials.AwsSessionCredentials;
import software.amazon.awssdk.awscore.exception.AwsServiceException;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.ec2.Ec2Client;
import software.amazon.awssdk.services.ec2.model.DescribeInstancesRequest;
import software.amazon.awssdk.services.ec2.model.DescribeInstancesResponse;
import software.amazon.awssdk.services.ec2.model.Instance;
import software.amazon.awssdk.services.ec2.model.InstanceStateName;
import software.amazon.awssdk.services.ec2.model.Reservation;

import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.BiFunction;
import java.util.regex.Pattern;

/**
 * Trusted server-side, read-only AWS outcome verifier for {@code UNKNOWN} executions.
 * <p>
 * Only supports {@link InfrastructureActionType#START_EC2_INSTANCE} and exclusively issues
 * read-only STS {@code AssumeRole} + {@code GetCallerIdentity} and EC2 {@code DescribeInstances}.
 * Never invokes {@code StartInstances} or any mutating AWS API.
 */
@Component
public class AwsExecutionOutcomeVerifier {

    private static final Logger log = LoggerFactory.getLogger(AwsExecutionOutcomeVerifier.class);
    private static final String VERIFICATION_SOURCE = "AWS_EC2_DESCRIBE_INSTANCES";
    private static final Pattern EC2_INSTANCE_ID_PATTERN = Pattern.compile("^i-[0-9a-f]{8,17}$");
    private static final Pattern AWS_ACCOUNT_ID_PATTERN = Pattern.compile("^\\d{12}$");

    private final AwsExecutionCredentialProvider credentialProvider;
    private final AwsActionExecutionProperties properties;
    private final BiFunction<AwsSessionCredentials, Region, Ec2Client> readOnlyEc2ClientFactory;
    private final Clock clock;

    @Autowired
    public AwsExecutionOutcomeVerifier(
            AwsExecutionCredentialProvider credentialProvider,
            AwsActionExecutionProperties properties) {
        this(
                credentialProvider,
                properties,
                (credentials, region) -> Ec2Client.builder()
                        .region(region)
                        .credentialsProvider(
                                software.amazon.awssdk.auth.credentials.StaticCredentialsProvider.create(credentials))
                        .overrideConfiguration(AwsEc2StartActionExecutor.readOnlyClientOverrideConfiguration(properties))
                        .build(),
                Clock.systemUTC());
    }

    AwsExecutionOutcomeVerifier(
            AwsExecutionCredentialProvider credentialProvider,
            AwsActionExecutionProperties properties,
            BiFunction<AwsSessionCredentials, Region, Ec2Client> readOnlyEc2ClientFactory,
            Clock clock) {
        this.credentialProvider = Objects.requireNonNull(credentialProvider, "credentialProvider is required");
        this.properties = Objects.requireNonNull(properties, "properties is required");
        this.readOnlyEc2ClientFactory = Objects.requireNonNull(readOnlyEc2ClientFactory, "readOnlyEc2ClientFactory is required");
        this.clock = Objects.requireNonNull(clock, "clock is required");
    }

    public TrustedAwsReconciliationEvidence verifyStartEc2Outcome(
            InfrastructureActionExecution execution,
            InfrastructureActionRequest request,
            CloudConnection connection,
            InfrastructureActionExecutionSnapshot snapshot) {
        OffsetDateTime credentialEvaluatedAt = OffsetDateTime.now(clock);

        if (execution == null || request == null || connection == null || snapshot == null) {
            return inconclusive(
                    execution,
                    "INVALID_VERIFICATION_CONTEXT",
                    "unknown",
                    null,
                    null,
                    "Verification context is incomplete; preserving UNKNOWN");
        }

        if (execution.getExecutionStatus() != InfrastructureActionExecutionStatus.UNKNOWN) {
            return inconclusive(
                    execution,
                    "EXECUTION_NOT_UNKNOWN",
                    "unknown",
                    null,
                    null,
                    "Execution is not in UNKNOWN state; preserving current state");
        }

        if (execution.getActionType() != InfrastructureActionType.START_EC2_INSTANCE
                || snapshot.actionType() != InfrastructureActionType.START_EC2_INSTANCE) {
            return inconclusive(
                    execution,
                    "UNSUPPORTED_VERIFICATION_ACTION_TYPE",
                    "unknown",
                    null,
                    null,
                    "Trusted AWS verification only supports START_EC2_INSTANCE; preserving UNKNOWN");
        }

        if (!identitiesMatch(execution, request, connection, snapshot)) {
            return inconclusive(
                    execution,
                    "IDENTITY_OR_TENANT_MISMATCH",
                    "unknown",
                    null,
                    null,
                    "Execution, request, connection, or snapshot identities do not match; preserving UNKNOWN");
        }

        if (!snapshot.matchesIntegrityDigest()) {
            return inconclusive(
                    execution,
                    "SNAPSHOT_DIGEST_MISMATCH",
                    "unknown",
                    null,
                    null,
                    "Execution snapshot failed integrity verification; preserving UNKNOWN");
        }

        if (!"AWS".equalsIgnoreCase(safeTrim(connection.getProvider()))) {
            return inconclusive(
                    execution,
                    "INVALID_CLOUD_PROVIDER",
                    "unknown",
                    null,
                    null,
                    "CloudConnection provider must be AWS; preserving UNKNOWN");
        }

        String awsAccountId = safeTrim(execution.getAwsAccountId());
        String connectionAccountId = safeTrim(connection.getAccountId());
        if (!AWS_ACCOUNT_ID_PATTERN.matcher(awsAccountId).matches()
                || !awsAccountId.equals(connectionAccountId)) {
            return inconclusive(
                    execution,
                    "ACCOUNT_MISMATCH",
                    "unknown",
                    null,
                    null,
                    "AWS account ID does not match CloudConnection; preserving UNKNOWN");
        }

        String awsRegion = safeTrim(execution.getAwsRegion());
        String connectionRegion = safeTrim(connection.getRegion());
        if (awsRegion.isEmpty() || !awsRegion.equals(connectionRegion)) {
            return inconclusive(
                    execution,
                    "REGION_MISMATCH",
                    "unknown",
                    null,
                    null,
                    "AWS region does not match CloudConnection; preserving UNKNOWN");
        }

        String instanceId = safeTrim(execution.getTargetExternalResourceId());
        if (!"EC2_INSTANCE".equalsIgnoreCase(safeTrim(execution.getTargetResourceType()))
                || !EC2_INSTANCE_ID_PATTERN.matcher(instanceId).matches()) {
            return inconclusive(
                    execution,
                    "INVALID_TARGET_INSTANCE",
                    "unknown",
                    null,
                    null,
                    "Target resource is not a valid EC2 instance ID; preserving UNKNOWN");
        }

        AwsExecutionCredentialProvider.ExecutionCredentials credentials;
        try {
            InfrastructureActionExecutionCommand verificationCommand = new InfrastructureActionExecutionCommand(
                    execution.getId(),
                    execution.getOrganizationId(),
                    execution.getCloudConnectionId(),
                    execution.getActionRequestId(),
                    execution.getId(),
                    execution.getActionType(),
                    execution.getTargetResourceId(),
                    instanceId,
                    execution.getTargetResourceType(),
                    awsAccountId,
                    awsRegion,
                    Map.of(),
                    new InfrastructureActionApprovalPolicy.ServerSideExecutionContext(
                            true,
                            true,
                            request.getRequestedByUserId() != null ? request.getRequestedByUserId() : execution.getTriggeredByUserId(),
                            OrganizationRole.ADMIN,
                            true,
                            null,
                            InfrastructureActionStatus.VALIDATED_DRY_RUN,
                            request.getRequestedByUserId(),
                            null,
                            true,
                            credentialEvaluatedAt));
            credentials = credentialProvider.assumeExecutionCredentials(verificationCommand, connection);
        } catch (AwsExecutionCredentialProvider.ExecutionCredentialException ex) {
            return inconclusive(
                    execution,
                    ex.getErrorCode(),
                    "unknown",
                    null,
                    null,
                    "AWS credential verification failed (" + ex.getErrorCode() + "); preserving UNKNOWN");
        }

        try (Ec2Client ec2Client = readOnlyEc2ClientFactory.apply(credentials.sessionCredentials(), Region.of(awsRegion))) {
            DescribeInstancesResponse response = ec2Client.describeInstances(
                    DescribeInstancesRequest.builder()
                            .instanceIds(instanceId)
                            .build());
            OffsetDateTime observedAt = OffsetDateTime.now(clock);
            String awsRequestId = response != null && response.responseMetadata() != null
                    ? response.responseMetadata().requestId()
                    : null;

            List<Instance> matched = new ArrayList<>();
            if (response != null && response.reservations() != null) {
                for (Reservation reservation : response.reservations()) {
                    if (reservation.ownerId() != null && !reservation.ownerId().isBlank()
                            && !awsAccountId.equals(reservation.ownerId().trim())) {
                        return inconclusive(
                                execution,
                                "ACCOUNT_MISMATCH",
                                "unknown",
                                null,
                                awsRequestId,
                                "EC2 reservation ownerId does not match expected AWS account; preserving UNKNOWN");
                    }
                    if (reservation.instances() != null) {
                        for (Instance instance : reservation.instances()) {
                            if (instanceId.equals(instance.instanceId())) {
                                matched.add(instance);
                            }
                        }
                    }
                }
            }

            if (matched.isEmpty()) {
                return inconclusive(
                        execution,
                        "INSTANCE_NOT_FOUND",
                        "missing",
                        null,
                        awsRequestId,
                        "EC2 instance not found during verification; preserving UNKNOWN");
            }
            if (matched.size() > 1) {
                return inconclusive(
                        execution,
                        "AMBIGUOUS_INSTANCE",
                        "ambiguous",
                        null,
                        awsRequestId,
                        "Multiple EC2 instances matched during verification; preserving UNKNOWN");
            }

            Instance instance = matched.getFirst();
            InstanceStateName stateName = instance.state() != null ? instance.state().name() : null;
            String observedState = stateName != null ? stateName.toString() : "unknown";

            if (stateName == InstanceStateName.RUNNING) {
                log.info(
                        "Trusted AWS verification confirmed RUNNING executionId={} instanceId={} accountId={} region={}",
                        execution.getId(),
                        instanceId,
                        awsAccountId,
                        awsRegion);
                return TrustedAwsReconciliationEvidence.verified(
                        ReconciliationOutcome.CONFIRMED_SUCCEEDED,
                        execution.getId(),
                        execution.getOrganizationId(),
                        execution.getCloudConnectionId(),
                        instanceId,
                        awsAccountId,
                        awsRegion,
                        observedState,
                        observedAt,
                        awsRequestId,
                        VERIFICATION_SOURCE,
                        execution.getSnapshotDigest(),
                        null,
                        "Trusted AWS DescribeInstances confirmed EC2 instance is running");
            }

            // Conservative mapping: stopped/pending/stopping/shutting-down/terminated never auto-fail
            return inconclusive(
                    execution,
                    "STATE_NOT_RUNNING",
                    observedState,
                    observedAt,
                    awsRequestId,
                    "Trusted AWS DescribeInstances observed '" + observedState
                            + "'; cannot conclusively establish StartInstances failure, preserving UNKNOWN");
        } catch (AwsServiceException ex) {
            String awsCode = ex.awsErrorDetails() != null && ex.awsErrorDetails().errorCode() != null
                    ? ex.awsErrorDetails().errorCode().trim()
                    : "AWS_DESCRIBE_FAILED";
            return inconclusive(
                    execution,
                    awsCode,
                    "unknown",
                    null,
                    ex.requestId(),
                    "AWS DescribeInstances verification error (" + awsCode + "); preserving UNKNOWN");
        } catch (Exception ex) {
            return inconclusive(
                    execution,
                    "VERIFICATION_ERROR",
                    "unknown",
                    null,
                    null,
                    "Unexpected error during read-only AWS verification ("
                            + ex.getClass().getSimpleName() + "); preserving UNKNOWN");
        }
    }

    private boolean identitiesMatch(
            InfrastructureActionExecution execution,
            InfrastructureActionRequest request,
            CloudConnection connection,
            InfrastructureActionExecutionSnapshot snapshot) {
        return Objects.equals(execution.getOrganizationId(), request.getOrganizationId())
                && Objects.equals(execution.getOrganizationId(), connection.getOrganizationId())
                && Objects.equals(execution.getOrganizationId(), snapshot.organizationId())
                && Objects.equals(execution.getCloudConnectionId(), request.getCloudConnectionId())
                && Objects.equals(execution.getCloudConnectionId(), connection.getId())
                && Objects.equals(execution.getCloudConnectionId(), snapshot.cloudConnectionId())
                && Objects.equals(execution.getActionRequestId(), request.getId())
                && Objects.equals(execution.getActionRequestId(), snapshot.actionRequestId())
                && Objects.equals(execution.getTargetResourceId(), snapshot.targetResourceId())
                && Objects.equals(execution.getTargetExternalResourceId(), snapshot.targetExternalResourceId());
    }

    private TrustedAwsReconciliationEvidence inconclusive(
            InfrastructureActionExecution execution,
            String failureCode,
            String observedState,
            OffsetDateTime verifiedAt,
            String awsRequestId,
            String summary) {
        return TrustedAwsReconciliationEvidence.verified(
                ReconciliationOutcome.STILL_UNCERTAIN,
                execution != null ? execution.getId() : null,
                execution != null ? execution.getOrganizationId() : null,
                execution != null ? execution.getCloudConnectionId() : null,
                execution != null ? execution.getTargetExternalResourceId() : null,
                execution != null ? execution.getAwsAccountId() : null,
                execution != null ? execution.getAwsRegion() : null,
                SensitiveDataSanitizer.sanitizeText(observedState, 80),
                verifiedAt,
                SensitiveDataSanitizer.sanitizeText(awsRequestId, 120),
                VERIFICATION_SOURCE,
                execution != null ? execution.getSnapshotDigest() : null,
                SensitiveDataSanitizer.sanitizeText(failureCode, 80),
                SensitiveDataSanitizer.sanitizeText(summary, 300));
    }

    private String safeTrim(String value) {
        return value == null ? "" : value.trim();
    }
}
