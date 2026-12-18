package com.infraxen.cloud.actions;

import com.infraxen.cloud.entity.CloudConnection;
import com.infraxen.cloud.entity.CloudResource;
import com.infraxen.cloud.repository.CloudConnectionRepository;
import com.infraxen.cloud.repository.CloudResourceRepository;
import com.infraxen.organization.entity.OrganizationRole;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.auth.credentials.AwsSessionCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.awscore.exception.AwsServiceException;
import software.amazon.awssdk.core.client.config.ClientOverrideConfiguration;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.retries.DefaultRetryStrategy;
import software.amazon.awssdk.services.ec2.Ec2Client;
import software.amazon.awssdk.services.ec2.model.DescribeInstancesRequest;
import software.amazon.awssdk.services.ec2.model.DescribeInstancesResponse;
import software.amazon.awssdk.services.ec2.model.Instance;
import software.amazon.awssdk.services.ec2.model.InstanceStateChange;
import software.amazon.awssdk.services.ec2.model.InstanceStateName;
import software.amazon.awssdk.services.ec2.model.Reservation;
import software.amazon.awssdk.services.ec2.model.StartInstancesRequest;
import software.amazon.awssdk.services.ec2.model.StartInstancesResponse;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.BiFunction;
import java.util.regex.Pattern;

/**
 * First real AWS execution adapter: {@link InfrastructureActionType#START_EC2_INSTANCE}.
 * <p>
 * Performs strict pre-execution tenant/connection/resource/state verification, assumes a dedicated
 * AWS execution IAM role via {@link AwsExecutionCredentialProvider}, issues a single non-retried
 * {@code StartInstances} call, and polls {@code DescribeInstances} with bounded timeouts.
 */
@Component
public class AwsEc2StartActionExecutor implements InfrastructureActionExecutor {

    private static final Logger log = LoggerFactory.getLogger(AwsEc2StartActionExecutor.class);
    private static final Pattern EC2_INSTANCE_ID_PATTERN = Pattern.compile("^i-[0-9a-f]{8,17}$");
    private static final Pattern AWS_ACCOUNT_ID_PATTERN = Pattern.compile("^\\d{12}$");

    private static final Set<String> DEFINITIVE_START_REJECTION_ERROR_CODES = Set.of(
            "unauthorizedoperation",
            "accessdenied",
            "accessdeniedexception",
            "authfailure",
            "invalidparametervalue",
            "invalidparametercombination",
            "missingparameter",
            "validationerror",
            "invalidinstanceid.malformed",
            "invalidinstanceid.notfound",
            "incorrectinstancestate",
            "unsupportedoperation",
            "operationnotpermitted",
            "dryrunoperation"
    );

    private static final Set<String> UNCERTAIN_START_ERROR_CODES = Set.of(
            "requesttimeout",
            "requesttimeoutexception",
            "priorrequestnotcomplete",
            "throttling",
            "throttlingexception",
            "requestlimitexceeded",
            "internalerror",
            "serviceunavailable"
    );

    @FunctionalInterface
    interface Sleeper {
        void sleep(long millis) throws InterruptedException;
    }

    private final CloudConnectionRepository cloudConnectionRepository;
    private final CloudResourceRepository cloudResourceRepository;
    private final AwsExecutionCredentialProvider credentialProvider;
    private final AwsActionExecutionProperties properties;
    private final BiFunction<AwsSessionCredentials, Region, Ec2Client> readOnlyEc2ClientFactory;
    private final BiFunction<AwsSessionCredentials, Region, Ec2Client> mutationEc2ClientFactory;
    private final Sleeper sleeper;
    private final Clock clock;

    @Autowired
    public AwsEc2StartActionExecutor(
            CloudConnectionRepository cloudConnectionRepository,
            CloudResourceRepository cloudResourceRepository,
            AwsExecutionCredentialProvider credentialProvider,
            AwsActionExecutionProperties properties) {
        this(
                cloudConnectionRepository,
                cloudResourceRepository,
                credentialProvider,
                properties,
                defaultReadOnlyEc2ClientFactory(properties),
                defaultMutationEc2ClientFactory(properties),
                Thread::sleep,
                Clock.systemUTC());
    }

    AwsEc2StartActionExecutor(
            CloudConnectionRepository cloudConnectionRepository,
            CloudResourceRepository cloudResourceRepository,
            AwsExecutionCredentialProvider credentialProvider,
            AwsActionExecutionProperties properties,
            BiFunction<AwsSessionCredentials, Region, Ec2Client> ec2ClientFactory,
            Sleeper sleeper,
            Clock clock) {
        this(
                cloudConnectionRepository,
                cloudResourceRepository,
                credentialProvider,
                properties,
                ec2ClientFactory,
                ec2ClientFactory,
                sleeper,
                clock);
    }

    AwsEc2StartActionExecutor(
            CloudConnectionRepository cloudConnectionRepository,
            CloudResourceRepository cloudResourceRepository,
            AwsExecutionCredentialProvider credentialProvider,
            AwsActionExecutionProperties properties,
            BiFunction<AwsSessionCredentials, Region, Ec2Client> readOnlyEc2ClientFactory,
            BiFunction<AwsSessionCredentials, Region, Ec2Client> mutationEc2ClientFactory,
            Sleeper sleeper,
            Clock clock) {
        this.cloudConnectionRepository = Objects.requireNonNull(cloudConnectionRepository, "cloudConnectionRepository is required");
        this.cloudResourceRepository = Objects.requireNonNull(cloudResourceRepository, "cloudResourceRepository is required");
        this.credentialProvider = Objects.requireNonNull(credentialProvider, "credentialProvider is required");
        this.properties = Objects.requireNonNull(properties, "properties is required");
        this.readOnlyEc2ClientFactory = Objects.requireNonNull(readOnlyEc2ClientFactory, "readOnlyEc2ClientFactory is required");
        this.mutationEc2ClientFactory = Objects.requireNonNull(mutationEc2ClientFactory, "mutationEc2ClientFactory is required");
        this.sleeper = Objects.requireNonNull(sleeper, "sleeper is required");
        this.clock = Objects.requireNonNull(clock, "clock is required");
    }

    @Override
    public InfrastructureActionType supportedActionType() {
        return InfrastructureActionType.START_EC2_INSTANCE;
    }

    @Override
    public InfrastructureActionExecutionResult execute(InfrastructureActionExecutionCommand command) {
        if (command == null) {
            return failed("INVALID_COMMAND", "Execution command is required", Map.of());
        }
        if (command.actionType() != InfrastructureActionType.START_EC2_INSTANCE) {
            return failed(
                    "UNSUPPORTED_ACTION_TYPE",
                    "AwsEc2StartActionExecutor only supports START_EC2_INSTANCE",
                    Map.of("actionType", String.valueOf(command.actionType())));
        }

        if (!isTrustedExecutionContext(command.executionContext())) {
            return failed(
                    "UNTRUSTED_EXECUTION_CONTEXT",
                    "Execution context must be trusted and belong to ADMIN or OWNER",
                    Map.of());
        }

        if (!"EC2_INSTANCE".equalsIgnoreCase(safeTrim(command.targetResourceType()))) {
            return failed(
                    "INVALID_TARGET_RESOURCE_TYPE",
                    "START_EC2_INSTANCE requires targetResourceType EC2_INSTANCE",
                    Map.of("targetResourceType", String.valueOf(command.targetResourceType())));
        }

        String instanceId = safeTrim(command.targetExternalResourceId());
        if (!EC2_INSTANCE_ID_PATTERN.matcher(instanceId).matches()) {
            return failed(
                    "INVALID_INSTANCE_ID",
                    "Target external resource ID must be a valid EC2 instance ID",
                    Map.of("instanceId", instanceId));
        }

        String awsAccountId = safeTrim(command.awsAccountId());
        if (!AWS_ACCOUNT_ID_PATTERN.matcher(awsAccountId).matches()) {
            return failed(
                    "INVALID_AWS_ACCOUNT_ID",
                    "A valid 12-digit AWS account ID is required",
                    Map.of());
        }

        String awsRegion = safeTrim(command.awsRegion());
        if (awsRegion.isEmpty()) {
            return failed("INVALID_AWS_REGION", "AWS region is required", Map.of());
        }

        CloudConnection connection = cloudConnectionRepository
                .findByIdAndOrganizationId(command.cloudConnectionId(), command.organizationId())
                .orElse(null);
        if (connection == null) {
            return failed(
                    "CLOUD_CONNECTION_NOT_FOUND",
                    "CloudConnection not found for organization",
                    Map.of());
        }
        if (!"AWS".equalsIgnoreCase(safeTrim(connection.getProvider()))) {
            return failed(
                    "INVALID_CLOUD_PROVIDER",
                    "CloudConnection provider must be AWS",
                    Map.of("provider", String.valueOf(connection.getProvider())));
        }
        if (!awsAccountId.equals(safeTrim(connection.getAccountId()))) {
            return failed(
                    "ACCOUNT_MISMATCH",
                    "CloudConnection accountId does not match execution command awsAccountId",
                    Map.of());
        }
        if (!awsRegion.equals(safeTrim(connection.getRegion()))) {
            return failed(
                    "REGION_MISMATCH",
                    "CloudConnection region does not match execution command awsRegion",
                    Map.of("connectionRegion", safeTrim(connection.getRegion()), "commandRegion", awsRegion));
        }

        CloudResource resource = cloudResourceRepository
                .findByIdAndCloudConnectionId(command.targetResourceId(), command.cloudConnectionId())
                .orElse(null);
        if (resource == null) {
            return failed(
                    "TARGET_RESOURCE_NOT_FOUND",
                    "Target CloudResource not found for cloud connection",
                    Map.of());
        }
        if (!"EC2_INSTANCE".equalsIgnoreCase(safeTrim(resource.getResourceType()))
                || !instanceId.equals(safeTrim(resource.getExternalResourceId()))) {
            return failed(
                    "TARGET_RESOURCE_MISMATCH",
                    "Target CloudResource does not match expected EC2_INSTANCE identity",
                    Map.of("instanceId", instanceId));
        }

        AwsExecutionCredentialProvider.ExecutionCredentials credentials;
        try {
            credentials = credentialProvider.assumeExecutionCredentials(command, connection);
        } catch (AwsExecutionCredentialProvider.ExecutionCredentialException ex) {
            return failed(
                    ex.getErrorCode(),
                    sanitizeMessage(ex.getMessage()),
                    baseMetadata(instanceId, awsAccountId, awsRegion, null));
        }

        Map<String, Object> baseMeta = baseMetadata(instanceId, awsAccountId, awsRegion, credentials.executionRoleArn());
        boolean mutationAttempted = false;

        try (Ec2Client readOnlyClient = readOnlyEc2ClientFactory.apply(credentials.sessionCredentials(), Region.of(awsRegion));
             Ec2Client mutationClient = mutationEc2ClientFactory.apply(credentials.sessionCredentials(), Region.of(awsRegion))) {
            // 1. Pre-mutation read-only check
            DescribeInstancesResult preCheck = describeSingleInstance(readOnlyClient, instanceId, awsAccountId);
            if (preCheck.errorCode() != null) {
                return failed(preCheck.errorCode(), preCheck.errorMessage(), baseMeta);
            }

            InstanceStateName initialState = preCheck.stateName();
            if (initialState != InstanceStateName.STOPPED) {
                Map<String, Object> meta = new LinkedHashMap<>(baseMeta);
                meta.put("observedState", initialState != null ? initialState.toString() : "unknown");
                return failed(
                        "INVALID_INSTANCE_STATE",
                        "EC2 instance must be in 'stopped' state before starting; observed '"
                                + (initialState != null ? initialState.toString() : "unknown") + "'",
                        meta);
            }

            // 2. Single StartInstances mutation call (never retried by SDK or application)
            StartInstancesResponse startResponse;
            mutationAttempted = true;
            try {
                startResponse = mutationClient.startInstances(
                        StartInstancesRequest.builder()
                                .instanceIds(instanceId)
                                .build());
            } catch (AwsServiceException ex) {
                return classifyStartServiceException(ex, baseMeta);
            } catch (Exception ex) {
                return unknown(
                        "START_INSTANCES_TRANSPORT_UNCERTAIN",
                        "EC2 StartInstances call failed with uncertain outcome: " + sanitizeMessage(ex.getMessage()),
                        baseMeta);
            }

            Map<String, Object> postStartMeta = new LinkedHashMap<>(baseMeta);
            postStartMeta.put("previousState", "stopped");
            if (startResponse != null && startResponse.responseMetadata() != null
                    && startResponse.responseMetadata().requestId() != null) {
                postStartMeta.put("startRequestId", startResponse.responseMetadata().requestId());
            }
            if (startResponse != null && startResponse.startingInstances() != null) {
                startResponse.startingInstances().stream()
                        .filter(change -> instanceId.equals(change.instanceId()))
                        .findFirst()
                        .ifPresent(change -> addStateChangeMetadata(change, postStartMeta));
            }

            log.info(
                    "Issued EC2 StartInstances for executionId={} instanceId={} accountId={} region={}",
                    command.executionId(),
                    instanceId,
                    awsAccountId,
                    awsRegion);

            // 3. Bounded post-mutation verification polling (read-only client)
            return pollUntilRunning(readOnlyClient, instanceId, awsAccountId, postStartMeta);
        } catch (Exception ex) {
            if (mutationAttempted) {
                return unknown(
                        "POST_DISPATCH_UNEXPECTED_ERROR",
                        "Unexpected error after possible StartInstances dispatch: " + sanitizeMessage(ex.getMessage()),
                        baseMeta);
            }
            return failed(
                    "EC2_CLIENT_ERROR",
                    "Unexpected error before EC2 StartInstances dispatch: " + sanitizeMessage(ex.getMessage()),
                    baseMeta);
        }
    }

    private DescribeInstancesResult describeSingleInstance(
            Ec2Client ec2Client,
            String instanceId,
            String expectedAccountId) {
        DescribeInstancesResponse response;
        try {
            response = ec2Client.describeInstances(
                    DescribeInstancesRequest.builder()
                            .instanceIds(instanceId)
                            .build());
        } catch (AwsServiceException ex) {
            String awsCode = ex.awsErrorDetails() != null && ex.awsErrorDetails().errorCode() != null
                    ? ex.awsErrorDetails().errorCode()
                    : "AWS_DESCRIBE_FAILED";
            String msg = ex.awsErrorDetails() != null && ex.awsErrorDetails().errorMessage() != null
                    ? ex.awsErrorDetails().errorMessage()
                    : ex.getMessage();
            return DescribeInstancesResult.error(awsCode, sanitizeMessage(msg));
        } catch (Exception ex) {
            return DescribeInstancesResult.error(
                    "DESCRIBE_INSTANCES_FAILED",
                    "Failed to query EC2 instance state: " + sanitizeMessage(ex.getMessage()));
        }

        List<Instance> matched = new ArrayList<>();
        if (response != null && response.reservations() != null) {
            for (Reservation reservation : response.reservations()) {
                if (reservation.ownerId() != null && !reservation.ownerId().isBlank()
                        && !expectedAccountId.equals(reservation.ownerId().trim())) {
                    return DescribeInstancesResult.error(
                            "ACCOUNT_MISMATCH",
                            "EC2 reservation ownerId does not match expected AWS account");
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
            return DescribeInstancesResult.error(
                    "INSTANCE_NOT_FOUND",
                    "EC2 instance " + instanceId + " was not found in target account/region");
        }
        if (matched.size() > 1) {
            return DescribeInstancesResult.error(
                    "AMBIGUOUS_INSTANCE",
                    "Multiple EC2 instances matched " + instanceId);
        }

        Instance instance = matched.getFirst();
        InstanceStateName stateName = instance.state() != null ? instance.state().name() : null;
        return DescribeInstancesResult.ok(stateName);
    }

    private InfrastructureActionExecutionResult pollUntilRunning(
            Ec2Client ec2Client,
            String instanceId,
            String expectedAccountId,
            Map<String, Object> baseMeta) {
        Duration timeout = properties.getVerificationTimeout() != null && !properties.getVerificationTimeout().isNegative()
                ? properties.getVerificationTimeout()
                : Duration.ofSeconds(60);
        Duration pollInterval = properties.getVerificationPollInterval() != null
                && !properties.getVerificationPollInterval().isNegative()
                ? properties.getVerificationPollInterval()
                : Duration.ofSeconds(3);
        int maxAttempts = Math.max(1, properties.getMaxVerificationAttempts());

        Instant deadline = Instant.now(clock).plus(timeout);
        InstanceStateName lastObservedState = null;

        for (int attempt = 1; attempt <= maxAttempts; attempt++) {
            DescribeInstancesResult pollResult = describeSingleInstance(ec2Client, instanceId, expectedAccountId);
            if (pollResult.errorCode() != null) {
                Map<String, Object> meta = new LinkedHashMap<>(baseMeta);
                meta.put("pollAttempts", attempt);
                return unknown(
                        "POST_START_VERIFICATION_UNCERTAIN",
                        "EC2 StartInstances was sent, but post-start DescribeInstances verification failed: "
                                + pollResult.errorMessage(),
                        meta);
            }

            lastObservedState = pollResult.stateName();
            if (lastObservedState == InstanceStateName.RUNNING) {
                Map<String, Object> meta = new LinkedHashMap<>(baseMeta);
                meta.put("observedState", "running");
                meta.put("pollAttempts", attempt);
                return new InfrastructureActionExecutionResult(
                        InfrastructureActionExecutionStatus.SUCCEEDED,
                        "EC2_STATE_CONFIRMED_RUNNING",
                        null,
                        null,
                        meta);
            }

            if (lastObservedState == InstanceStateName.TERMINATED
                    || lastObservedState == InstanceStateName.SHUTTING_DOWN) {
                Map<String, Object> meta = new LinkedHashMap<>(baseMeta);
                meta.put("observedState", lastObservedState.toString());
                meta.put("pollAttempts", attempt);
                return unknown(
                        "UNEXPECTED_POST_DISPATCH_STATE",
                        "EC2 instance observed in '" + lastObservedState
                                + "' state after StartInstances dispatch; outcome is uncertain and requires reconciliation",
                        meta);
            }

            if (attempt >= maxAttempts || !Instant.now(clock).isBefore(deadline)) {
                break;
            }

            long remainingMillis = Duration.between(Instant.now(clock), deadline).toMillis();
            if (remainingMillis <= 0) {
                break;
            }
            long sleepMillis = Math.min(pollInterval.toMillis(), remainingMillis);
            if (sleepMillis > 0) {
                try {
                    sleeper.sleep(sleepMillis);
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                    Map<String, Object> meta = new LinkedHashMap<>(baseMeta);
                    meta.put("pollAttempts", attempt);
                    if (lastObservedState != null) {
                        meta.put("observedState", lastObservedState.toString());
                    }
                    return unknown(
                            "VERIFICATION_INTERRUPTED",
                            "Interrupted while verifying EC2 instance start state",
                            meta);
                }
            }
        }

        Map<String, Object> uncertainMeta = new LinkedHashMap<>(baseMeta);
        uncertainMeta.put("observedState", lastObservedState != null ? lastObservedState.toString() : "unknown");
        return new InfrastructureActionExecutionResult(
                InfrastructureActionExecutionStatus.UNKNOWN,
                "EC2_START_VERIFICATION_UNCERTAIN",
                "VERIFICATION_DEADLINE_EXCEEDED",
                "EC2 StartInstances was dispatched, but instance did not reach 'running' state before verification deadline; reconcile before retry",
                uncertainMeta);
    }

    private InfrastructureActionExecutionResult classifyStartServiceException(
            AwsServiceException ex,
            Map<String, Object> baseMeta) {
        String awsCode = ex.awsErrorDetails() != null && ex.awsErrorDetails().errorCode() != null
                ? ex.awsErrorDetails().errorCode().trim()
                : "AWS_START_FAILED";
        String awsMsg = ex.awsErrorDetails() != null && ex.awsErrorDetails().errorMessage() != null
                ? ex.awsErrorDetails().errorMessage()
                : ex.getMessage();
        int status = ex.statusCode();
        String normalizedCode = awsCode.toLowerCase(Locale.ROOT);

        if (status == 408 || status == 429 || status < 400 || status >= 500
                || UNCERTAIN_START_ERROR_CODES.contains(normalizedCode)) {
            return unknown(
                    awsCode,
                    "EC2 StartInstances returned uncertain response (status " + status + ", code " + awsCode + "): "
                            + sanitizeMessage(awsMsg),
                    baseMeta);
        }

        if (DEFINITIVE_START_REJECTION_ERROR_CODES.contains(normalizedCode)) {
            return failed(awsCode, sanitizeMessage(awsMsg), baseMeta);
        }

        return unknown(
                awsCode,
                "EC2 StartInstances returned unconfirmed 4xx response (status " + status + ", code " + awsCode + "): "
                        + sanitizeMessage(awsMsg),
                baseMeta);
    }

    private boolean isTrustedExecutionContext(InfrastructureActionApprovalPolicy.ServerSideExecutionContext ctx) {
        if (ctx == null
                || !ctx.userAuthenticated()
                || !ctx.organizationMember()
                || !ctx.tenantAndResourceScoped()
                || !ctx.executionSupported()
                || ctx.actorUserId() == null) {
            return false;
        }
        OrganizationRole role = ctx.actorRole();
        return role == OrganizationRole.ADMIN || role == OrganizationRole.OWNER;
    }

    private void addStateChangeMetadata(InstanceStateChange change, Map<String, Object> meta) {
        if (change.currentState() != null && change.currentState().nameAsString() != null) {
            meta.put("startTransitionCurrentState", change.currentState().nameAsString());
        }
        if (change.previousState() != null && change.previousState().nameAsString() != null) {
            meta.put("startTransitionPreviousState", change.previousState().nameAsString());
        }
    }

    private Map<String, Object> baseMetadata(
            String instanceId,
            String awsAccountId,
            String awsRegion,
            String executionRoleArn) {
        Map<String, Object> meta = new LinkedHashMap<>();
        meta.put("instanceId", instanceId);
        meta.put("awsAccountId", awsAccountId);
        meta.put("awsRegion", awsRegion);
        if (executionRoleArn != null && !executionRoleArn.isBlank()) {
            meta.put("executionRoleArn", executionRoleArn);
        }
        return meta;
    }

    private InfrastructureActionExecutionResult failed(
            String failureCode,
            String failureMessage,
            Map<String, Object> metadata) {
        return new InfrastructureActionExecutionResult(
                InfrastructureActionExecutionStatus.FAILED,
                "FAILED",
                failureCode,
                failureMessage,
                metadata);
    }

    private InfrastructureActionExecutionResult unknown(
            String failureCode,
            String failureMessage,
            Map<String, Object> metadata) {
        return new InfrastructureActionExecutionResult(
                InfrastructureActionExecutionStatus.UNKNOWN,
                "UNCERTAIN",
                failureCode,
                failureMessage,
                metadata);
    }

    private String safeTrim(String value) {
        return value == null ? "" : value.trim();
    }

    private String sanitizeMessage(String message) {
        String safe = SensitiveDataSanitizer.sanitizeText(message, 300);
        return safe != null ? safe : "AWS execution error";
    }

    static ClientOverrideConfiguration readOnlyClientOverrideConfiguration(
            AwsActionExecutionProperties properties) {
        Duration callTimeout = properties.getAwsApiCallTimeout() != null
                ? properties.getAwsApiCallTimeout()
                : Duration.ofSeconds(30);
        Duration attemptTimeout = properties.getAwsApiAttemptTimeout() != null
                ? properties.getAwsApiAttemptTimeout()
                : Duration.ofSeconds(10);
        return ClientOverrideConfiguration.builder()
                .apiCallTimeout(callTimeout)
                .apiCallAttemptTimeout(attemptTimeout)
                .build();
    }

    static ClientOverrideConfiguration mutationClientOverrideConfiguration(
            AwsActionExecutionProperties properties) {
        Duration callTimeout = properties.getAwsApiCallTimeout() != null
                ? properties.getAwsApiCallTimeout()
                : Duration.ofSeconds(30);
        Duration attemptTimeout = properties.getAwsApiAttemptTimeout() != null
                ? properties.getAwsApiAttemptTimeout()
                : Duration.ofSeconds(10);
        return ClientOverrideConfiguration.builder()
                .apiCallTimeout(callTimeout)
                .apiCallAttemptTimeout(attemptTimeout)
                .retryStrategy(DefaultRetryStrategy.doNotRetry())
                .build();
    }

    private static BiFunction<AwsSessionCredentials, Region, Ec2Client> defaultReadOnlyEc2ClientFactory(
            AwsActionExecutionProperties properties) {
        return (credentials, region) -> Ec2Client.builder()
                .region(region)
                .credentialsProvider(StaticCredentialsProvider.create(credentials))
                .overrideConfiguration(readOnlyClientOverrideConfiguration(properties))
                .build();
    }

    private static BiFunction<AwsSessionCredentials, Region, Ec2Client> defaultMutationEc2ClientFactory(
            AwsActionExecutionProperties properties) {
        return (credentials, region) -> Ec2Client.builder()
                .region(region)
                .credentialsProvider(StaticCredentialsProvider.create(credentials))
                .overrideConfiguration(mutationClientOverrideConfiguration(properties))
                .build();
    }

    private record DescribeInstancesResult(
            InstanceStateName stateName,
            String errorCode,
            String errorMessage) {
        static DescribeInstancesResult ok(InstanceStateName stateName) {
            return new DescribeInstancesResult(stateName, null, null);
        }

        static DescribeInstancesResult error(String errorCode, String errorMessage) {
            return new DescribeInstancesResult(null, errorCode, errorMessage);
        }
    }
}
