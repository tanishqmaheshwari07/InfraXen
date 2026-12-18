package com.infraxen.cloud.actions;

import com.infraxen.cloud.entity.CloudConnection;
import com.infraxen.cloud.entity.CloudResource;
import com.infraxen.cloud.repository.CloudConnectionRepository;
import com.infraxen.cloud.repository.CloudResourceRepository;
import com.infraxen.organization.entity.OrganizationRole;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import software.amazon.awssdk.auth.credentials.AwsSessionCredentials;
import software.amazon.awssdk.awscore.exception.AwsErrorDetails;
import software.amazon.awssdk.core.exception.SdkClientException;
import software.amazon.awssdk.services.ec2.Ec2Client;
import software.amazon.awssdk.services.ec2.model.DescribeInstancesRequest;
import software.amazon.awssdk.services.ec2.model.DescribeInstancesResponse;
import software.amazon.awssdk.services.ec2.model.Ec2Exception;
import software.amazon.awssdk.services.ec2.model.Instance;
import software.amazon.awssdk.services.ec2.model.InstanceState;
import software.amazon.awssdk.services.ec2.model.InstanceStateChange;
import software.amazon.awssdk.services.ec2.model.InstanceStateName;
import software.amazon.awssdk.services.ec2.model.Reservation;
import software.amazon.awssdk.services.ec2.model.StartInstancesRequest;
import software.amazon.awssdk.services.ec2.model.StartInstancesResponse;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class AwsEc2StartActionExecutorTest {

    private static final String ACCOUNT_ID = "123456789012";
    private static final String REGION = "us-east-1";
    private static final String INSTANCE_ID = "i-0123456789abcdef0";
    private static final String EXEC_ROLE = "arn:aws:iam::123456789012:role/InfraXenExecutionRole";

    private CloudConnectionRepository connectionRepository;
    private CloudResourceRepository resourceRepository;
    private AwsExecutionCredentialProvider credentialProvider;
    private AwsActionExecutionProperties properties;
    private Ec2Client ec2Client;
    private AwsEc2StartActionExecutor executor;

    private UUID orgId;
    private UUID connectionId;
    private UUID resourceId;

    @BeforeEach
    void setUp() {
        connectionRepository = mock(CloudConnectionRepository.class);
        resourceRepository = mock(CloudResourceRepository.class);
        credentialProvider = mock(AwsExecutionCredentialProvider.class);
        properties = new AwsActionExecutionProperties();
        properties.setVerificationTimeout(Duration.ofSeconds(10));
        properties.setVerificationPollInterval(Duration.ofMillis(1));
        properties.setMaxVerificationAttempts(3);
        ec2Client = mock(Ec2Client.class);

        executor = new AwsEc2StartActionExecutor(
                connectionRepository,
                resourceRepository,
                credentialProvider,
                properties,
                (creds, region) -> ec2Client,
                millis -> {
                },
                Clock.fixed(Instant.parse("2026-01-01T00:00:00Z"), ZoneOffset.UTC));

        orgId = UUID.randomUUID();
        connectionId = UUID.randomUUID();
        resourceId = UUID.randomUUID();

        when(connectionRepository.findByIdAndOrganizationId(connectionId, orgId))
                .thenReturn(Optional.of(buildConnection()));
        when(resourceRepository.findByIdAndCloudConnectionId(resourceId, connectionId))
                .thenReturn(Optional.of(buildResource()));
        when(credentialProvider.assumeExecutionCredentials(any(), any()))
                .thenReturn(new AwsExecutionCredentialProvider.ExecutionCredentials(
                        AwsSessionCredentials.create("ASIAKEY", "SECRET", "TOKEN"),
                        EXEC_ROLE,
                        "arn:aws:sts::123456789012:assumed-role/InfraXenExecutionRole/session",
                        ACCOUNT_ID));
    }

    @Test
    void supportsStartEc2InstanceOnly() {
        assertEquals(InfrastructureActionType.START_EC2_INSTANCE, executor.supportedActionType());

        ActionExecutionExecutorRegistry registry = new ActionExecutionExecutorRegistry(java.util.List.of(executor));
        assertEquals(Optional.of(executor), registry.findExecutor(InfrastructureActionType.START_EC2_INSTANCE));
        assertEquals(Optional.empty(), registry.findExecutor(InfrastructureActionType.STOP_EC2_INSTANCE));
        assertEquals(Optional.empty(), registry.findExecutor(InfrastructureActionType.DELETE_EBS_VOLUME));
        assertEquals(Optional.empty(), registry.findExecutor(InfrastructureActionType.MODIFY_SECURITY_GROUP_INGRESS));
    }

    @Test
    void startsStoppedInstanceAndPollsUntilRunning() {
        when(ec2Client.describeInstances(any(DescribeInstancesRequest.class)))
                .thenReturn(describeResponse(ACCOUNT_ID, INSTANCE_ID, InstanceStateName.STOPPED))
                .thenReturn(describeResponse(ACCOUNT_ID, INSTANCE_ID, InstanceStateName.PENDING))
                .thenReturn(describeResponse(ACCOUNT_ID, INSTANCE_ID, InstanceStateName.RUNNING));

        when(ec2Client.startInstances(any(StartInstancesRequest.class)))
                .thenReturn(StartInstancesResponse.builder()
                        .startingInstances(InstanceStateChange.builder()
                                .instanceId(INSTANCE_ID)
                                .previousState(InstanceState.builder().name(InstanceStateName.STOPPED).build())
                                .currentState(InstanceState.builder().name(InstanceStateName.PENDING).build())
                                .build())
                        .build());

        InfrastructureActionExecutionResult result = executor.execute(buildCommand(OrganizationRole.ADMIN, true));

        assertEquals(InfrastructureActionExecutionStatus.SUCCEEDED, result.outcomeStatus());
        assertEquals("EC2_STATE_CONFIRMED_RUNNING", result.verificationStatus());
        assertNull(result.failureCode());
        assertEquals("running", result.sanitizedResultMetadata().get("observedState"));
        assertEquals(2, result.sanitizedResultMetadata().get("pollAttempts"));
        verify(ec2Client, times(1)).startInstances(any(StartInstancesRequest.class));
        verify(ec2Client, times(3)).describeInstances(any(DescribeInstancesRequest.class));
    }

    @Test
    void rejectsUntrustedExecutionContextBeforeAwsCalls() {
        InfrastructureActionExecutionResult result = executor.execute(buildCommand(OrganizationRole.ADMIN, false));

        assertEquals(InfrastructureActionExecutionStatus.FAILED, result.outcomeStatus());
        assertEquals("UNTRUSTED_EXECUTION_CONTEXT", result.failureCode());
        verifyNoInteractions(credentialProvider, ec2Client);
    }

    @Test
    void rejectsMemberRoleBeforeAwsCalls() {
        InfrastructureActionExecutionResult result = executor.execute(buildCommand(OrganizationRole.MEMBER, true));

        assertEquals(InfrastructureActionExecutionStatus.FAILED, result.outcomeStatus());
        assertEquals("UNTRUSTED_EXECUTION_CONTEXT", result.failureCode());
        verifyNoInteractions(credentialProvider, ec2Client);
    }

    @Test
    void failsPreCheckWhenInstanceNotStoppedAndNeverCallsStartInstances() {
        when(ec2Client.describeInstances(any(DescribeInstancesRequest.class)))
                .thenReturn(describeResponse(ACCOUNT_ID, INSTANCE_ID, InstanceStateName.RUNNING));

        InfrastructureActionExecutionResult result = executor.execute(buildCommand(OrganizationRole.OWNER, true));

        assertEquals(InfrastructureActionExecutionStatus.FAILED, result.outcomeStatus());
        assertEquals("INVALID_INSTANCE_STATE", result.failureCode());
        verify(ec2Client, never()).startInstances(any(StartInstancesRequest.class));
    }

    @Test
    void failsPreCheckWhenInstanceMissingOrAccountMismatched() {
        when(ec2Client.describeInstances(any(DescribeInstancesRequest.class)))
                .thenReturn(describeResponse("999999999999", INSTANCE_ID, InstanceStateName.STOPPED));

        InfrastructureActionExecutionResult result = executor.execute(buildCommand(OrganizationRole.ADMIN, true));

        assertEquals(InfrastructureActionExecutionStatus.FAILED, result.outcomeStatus());
        assertEquals("ACCOUNT_MISMATCH", result.failureCode());
        verify(ec2Client, never()).startInstances(any(StartInstancesRequest.class));
    }

    @Test
    void returnsFailedOnClient4xxFromStartInstancesWithoutRetry() {
        when(ec2Client.describeInstances(any(DescribeInstancesRequest.class)))
                .thenReturn(describeResponse(ACCOUNT_ID, INSTANCE_ID, InstanceStateName.STOPPED));
        when(ec2Client.startInstances(any(StartInstancesRequest.class)))
                .thenThrow(Ec2Exception.builder()
                        .statusCode(403)
                        .awsErrorDetails(AwsErrorDetails.builder()
                                .errorCode("UnauthorizedOperation")
                                .errorMessage("Not authorized to call StartInstances")
                                .build())
                        .build());

        InfrastructureActionExecutionResult result = executor.execute(buildCommand(OrganizationRole.ADMIN, true));

        assertEquals(InfrastructureActionExecutionStatus.FAILED, result.outcomeStatus());
        assertEquals("UnauthorizedOperation", result.failureCode());
        verify(ec2Client, times(1)).startInstances(any(StartInstancesRequest.class));
    }

    @Test
    void returnsUnknownOnTransportOr5xxErrorFromStartInstancesWithoutRetry() {
        when(ec2Client.describeInstances(any(DescribeInstancesRequest.class)))
                .thenReturn(describeResponse(ACCOUNT_ID, INSTANCE_ID, InstanceStateName.STOPPED));
        when(ec2Client.startInstances(any(StartInstancesRequest.class)))
                .thenThrow(SdkClientException.create("Connection reset by peer"));

        InfrastructureActionExecutionResult result = executor.execute(buildCommand(OrganizationRole.ADMIN, true));

        assertEquals(InfrastructureActionExecutionStatus.UNKNOWN, result.outcomeStatus());
        assertEquals("START_INSTANCES_TRANSPORT_UNCERTAIN", result.failureCode());
        verify(ec2Client, times(1)).startInstances(any(StartInstancesRequest.class));
    }

    @Test
    void mutationClientExplicitlyDisablesRetriesToSingleAttempt() {
        var mutationOverride = AwsEc2StartActionExecutor.mutationClientOverrideConfiguration(properties);
        assertEquals(1, mutationOverride.retryStrategy().orElseThrow().maxAttempts());
    }

    @Test
    void returnsUnknownOnTransient5xxFromStartInstancesWithoutRetry() {
        when(ec2Client.describeInstances(any(DescribeInstancesRequest.class)))
                .thenReturn(describeResponse(ACCOUNT_ID, INSTANCE_ID, InstanceStateName.STOPPED));
        when(ec2Client.startInstances(any(StartInstancesRequest.class)))
                .thenThrow(Ec2Exception.builder()
                        .statusCode(503)
                        .awsErrorDetails(AwsErrorDetails.builder()
                                .errorCode("ServiceUnavailable")
                                .errorMessage("Temporary EC2 service outage")
                                .build())
                        .build());

        InfrastructureActionExecutionResult result = executor.execute(buildCommand(OrganizationRole.ADMIN, true));

        assertEquals(InfrastructureActionExecutionStatus.UNKNOWN, result.outcomeStatus());
        assertEquals("ServiceUnavailable", result.failureCode());
        verify(ec2Client, times(1)).startInstances(any(StartInstancesRequest.class));
    }

    @Test
    void returnsUnknownWhenPollingDeadlineExpiresWhilePending() {
        when(ec2Client.describeInstances(any(DescribeInstancesRequest.class)))
                .thenReturn(describeResponse(ACCOUNT_ID, INSTANCE_ID, InstanceStateName.STOPPED))
                .thenReturn(describeResponse(ACCOUNT_ID, INSTANCE_ID, InstanceStateName.PENDING))
                .thenReturn(describeResponse(ACCOUNT_ID, INSTANCE_ID, InstanceStateName.PENDING))
                .thenReturn(describeResponse(ACCOUNT_ID, INSTANCE_ID, InstanceStateName.PENDING));
        when(ec2Client.startInstances(any(StartInstancesRequest.class)))
                .thenReturn(StartInstancesResponse.builder().build());

        InfrastructureActionExecutionResult result = executor.execute(buildCommand(OrganizationRole.ADMIN, true));

        assertEquals(InfrastructureActionExecutionStatus.UNKNOWN, result.outcomeStatus());
        assertEquals("EC2_START_VERIFICATION_UNCERTAIN", result.verificationStatus());
        assertEquals("VERIFICATION_DEADLINE_EXCEEDED", result.failureCode());
        verify(ec2Client, times(1)).startInstances(any(StartInstancesRequest.class));
        verify(ec2Client, times(4)).describeInstances(any(DescribeInstancesRequest.class));
    }

    @Test
    void returnsUnknownOnUnexpectedExceptionAfterPossibleDispatch() {
        when(ec2Client.describeInstances(any(DescribeInstancesRequest.class)))
                .thenReturn(describeResponse(ACCOUNT_ID, INSTANCE_ID, InstanceStateName.STOPPED))
                .thenReturn(describeResponse(ACCOUNT_ID, INSTANCE_ID, InstanceStateName.RUNNING));
        when(ec2Client.startInstances(any(StartInstancesRequest.class)))
                .thenReturn(StartInstancesResponse.builder().build());
        doThrow(new IllegalStateException("Unexpected client close failure")).when(ec2Client).close();

        InfrastructureActionExecutionResult result = executor.execute(buildCommand(OrganizationRole.ADMIN, true));

        assertEquals(InfrastructureActionExecutionStatus.UNKNOWN, result.outcomeStatus());
        assertEquals("POST_DISPATCH_UNEXPECTED_ERROR", result.failureCode());
        verify(ec2Client, times(1)).startInstances(any(StartInstancesRequest.class));
    }

    @Test
    void returnsUnknownWhenPostStartVerificationFails() {
        when(ec2Client.describeInstances(any(DescribeInstancesRequest.class)))
                .thenReturn(describeResponse(ACCOUNT_ID, INSTANCE_ID, InstanceStateName.STOPPED))
                .thenThrow(SdkClientException.create("Temporary network error"));
        when(ec2Client.startInstances(any(StartInstancesRequest.class)))
                .thenReturn(StartInstancesResponse.builder().build());

        InfrastructureActionExecutionResult result = executor.execute(buildCommand(OrganizationRole.ADMIN, true));

        assertEquals(InfrastructureActionExecutionStatus.UNKNOWN, result.outcomeStatus());
        assertEquals("POST_START_VERIFICATION_UNCERTAIN", result.failureCode());
    }

    @Test
    void returnsUnknownWhenInstanceEntersTerminatedStateAfterStart() {
        when(ec2Client.describeInstances(any(DescribeInstancesRequest.class)))
                .thenReturn(describeResponse(ACCOUNT_ID, INSTANCE_ID, InstanceStateName.STOPPED))
                .thenReturn(describeResponse(ACCOUNT_ID, INSTANCE_ID, InstanceStateName.TERMINATED));
        when(ec2Client.startInstances(any(StartInstancesRequest.class)))
                .thenReturn(StartInstancesResponse.builder().build());

        InfrastructureActionExecutionResult result = executor.execute(buildCommand(OrganizationRole.ADMIN, true));

        assertEquals(InfrastructureActionExecutionStatus.UNKNOWN, result.outcomeStatus());
        assertEquals("UNEXPECTED_POST_DISPATCH_STATE", result.failureCode());
        verify(ec2Client, times(1)).startInstances(any(StartInstancesRequest.class));
    }

    @Test
    void returnsUnknownWhenInstanceEntersShuttingDownStateAfterStart() {
        when(ec2Client.describeInstances(any(DescribeInstancesRequest.class)))
                .thenReturn(describeResponse(ACCOUNT_ID, INSTANCE_ID, InstanceStateName.STOPPED))
                .thenReturn(describeResponse(ACCOUNT_ID, INSTANCE_ID, InstanceStateName.SHUTTING_DOWN));
        when(ec2Client.startInstances(any(StartInstancesRequest.class)))
                .thenReturn(StartInstancesResponse.builder().build());

        InfrastructureActionExecutionResult result = executor.execute(buildCommand(OrganizationRole.ADMIN, true));

        assertEquals(InfrastructureActionExecutionStatus.UNKNOWN, result.outcomeStatus());
        assertEquals("UNEXPECTED_POST_DISPATCH_STATE", result.failureCode());
        verify(ec2Client, times(1)).startInstances(any(StartInstancesRequest.class));
    }

    @Test
    void failsPreCheckWhenInstanceIsTerminatedAndNeverCallsStartInstances() {
        when(ec2Client.describeInstances(any(DescribeInstancesRequest.class)))
                .thenReturn(describeResponse(ACCOUNT_ID, INSTANCE_ID, InstanceStateName.TERMINATED));

        InfrastructureActionExecutionResult result = executor.execute(buildCommand(OrganizationRole.OWNER, true));

        assertEquals(InfrastructureActionExecutionStatus.FAILED, result.outcomeStatus());
        assertEquals("INVALID_INSTANCE_STATE", result.failureCode());
        verify(ec2Client, never()).startInstances(any(StartInstancesRequest.class));
    }

    @Test
    void returnsUnknownOnHttp408RequestTimeoutFromStartInstancesWithoutRetry() {
        when(ec2Client.describeInstances(any(DescribeInstancesRequest.class)))
                .thenReturn(describeResponse(ACCOUNT_ID, INSTANCE_ID, InstanceStateName.STOPPED));
        when(ec2Client.startInstances(any(StartInstancesRequest.class)))
                .thenThrow(Ec2Exception.builder()
                        .statusCode(408)
                        .awsErrorDetails(AwsErrorDetails.builder()
                                .errorCode("HttpTimeout")
                                .errorMessage("HTTP 408 Request Timeout")
                                .build())
                        .build());

        InfrastructureActionExecutionResult result = executor.execute(buildCommand(OrganizationRole.ADMIN, true));

        assertEquals(InfrastructureActionExecutionStatus.UNKNOWN, result.outcomeStatus());
        verify(ec2Client, times(1)).startInstances(any(StartInstancesRequest.class));
    }

    @Test
    void returnsUnknownOnAwsRequestTimeoutCodeEvenWith400Status() {
        when(ec2Client.describeInstances(any(DescribeInstancesRequest.class)))
                .thenReturn(describeResponse(ACCOUNT_ID, INSTANCE_ID, InstanceStateName.STOPPED));
        when(ec2Client.startInstances(any(StartInstancesRequest.class)))
                .thenThrow(Ec2Exception.builder()
                        .statusCode(400)
                        .awsErrorDetails(AwsErrorDetails.builder()
                                .errorCode("RequestTimeout")
                                .errorMessage("Your socket connection to the server was not read from or written to within the timeout period.")
                                .build())
                        .build());

        InfrastructureActionExecutionResult result = executor.execute(buildCommand(OrganizationRole.ADMIN, true));

        assertEquals(InfrastructureActionExecutionStatus.UNKNOWN, result.outcomeStatus());
        assertEquals("RequestTimeout", result.failureCode());
        verify(ec2Client, times(1)).startInstances(any(StartInstancesRequest.class));
    }

    @Test
    void returnsFailedOnDefinitiveAccessDeniedValidationAndNotFoundRejections() {
        for (String code : new String[]{"AccessDenied", "InvalidParameterValue", "InvalidInstanceID.NotFound"}) {
            Ec2Client localEc2 = mock(Ec2Client.class);
            AwsEc2StartActionExecutor localExecutor = new AwsEc2StartActionExecutor(
                    connectionRepository,
                    resourceRepository,
                    credentialProvider,
                    properties,
                    (creds, region) -> localEc2,
                    millis -> {},
                    Clock.fixed(Instant.parse("2026-01-01T00:00:00Z"), ZoneOffset.UTC));
            when(localEc2.describeInstances(any(DescribeInstancesRequest.class)))
                    .thenReturn(describeResponse(ACCOUNT_ID, INSTANCE_ID, InstanceStateName.STOPPED));
            when(localEc2.startInstances(any(StartInstancesRequest.class)))
                    .thenThrow(Ec2Exception.builder()
                            .statusCode(400)
                            .awsErrorDetails(AwsErrorDetails.builder()
                                    .errorCode(code)
                                    .errorMessage("Rejected: " + code)
                                    .build())
                            .build());

            InfrastructureActionExecutionResult result = localExecutor.execute(buildCommand(OrganizationRole.ADMIN, true));

            assertEquals(InfrastructureActionExecutionStatus.FAILED, result.outcomeStatus());
            assertEquals(code, result.failureCode());
            verify(localEc2, times(1)).startInstances(any(StartInstancesRequest.class));
        }
    }

    private DescribeInstancesResponse describeResponse(
            String ownerId,
            String instanceId,
            InstanceStateName stateName) {
        return DescribeInstancesResponse.builder()
                .reservations(Reservation.builder()
                        .ownerId(ownerId)
                        .instances(Instance.builder()
                                .instanceId(instanceId)
                                .state(InstanceState.builder().name(stateName).build())
                                .build())
                        .build())
                .build();
    }

    private CloudConnection buildConnection() {
        CloudConnection connection = new CloudConnection();
        connection.setId(connectionId);
        connection.setOrganizationId(orgId);
        connection.setProvider("AWS");
        connection.setAccountId(ACCOUNT_ID);
        connection.setRegion(REGION);
        connection.setExternalId("ext-123");
        connection.setRoleArn("arn:aws:iam::123456789012:role/InfraXenReadOnlyRole");
        return connection;
    }

    private CloudResource buildResource() {
        CloudResource resource = new CloudResource();
        resource.setId(resourceId);
        resource.setCloudConnectionId(connectionId);
        resource.setResourceType("EC2_INSTANCE");
        resource.setExternalResourceId(INSTANCE_ID);
        return resource;
    }

    @Test
    void pollUntilRunning_capsSleepDurationToRemainingDeadline() {
        AwsActionExecutionProperties tightProps = new AwsActionExecutionProperties();
        tightProps.setVerificationTimeout(java.time.Duration.ofMillis(5000));
        tightProps.setVerificationPollInterval(java.time.Duration.ofMillis(3000));
        tightProps.setMaxVerificationAttempts(5);

        java.util.concurrent.atomic.AtomicReference<Instant> nowRef =
                new java.util.concurrent.atomic.AtomicReference<>(Instant.parse("2026-01-01T00:00:00Z"));
        Clock advancingClock = new Clock() {
            @Override
            public java.time.ZoneId getZone() {
                return ZoneOffset.UTC;
            }

            @Override
            public Clock withZone(java.time.ZoneId zone) {
                return this;
            }

            @Override
            public Instant instant() {
                return nowRef.get();
            }
        };
        java.util.List<Long> recordedSleeps = new java.util.ArrayList<>();
        AwsEc2StartActionExecutor.Sleeper trackingSleeper = millis -> {
            recordedSleeps.add(millis);
            nowRef.set(nowRef.get().plusMillis(millis));
        };

        AwsEc2StartActionExecutor timedExecutor = new AwsEc2StartActionExecutor(
                connectionRepository,
                resourceRepository,
                credentialProvider,
                tightProps,
                (creds, region) -> ec2Client,
                trackingSleeper,
                advancingClock
        );

        when(ec2Client.describeInstances(any(DescribeInstancesRequest.class)))
                .thenReturn(describeResponse(ACCOUNT_ID, INSTANCE_ID, InstanceStateName.STOPPED));
        when(ec2Client.startInstances(any(StartInstancesRequest.class)))
                .thenReturn(StartInstancesResponse.builder().build());

        InfrastructureActionExecutionResult result = timedExecutor.execute(buildCommand(OrganizationRole.ADMIN, true));
        assertEquals(InfrastructureActionExecutionStatus.UNKNOWN, result.outcomeStatus());
        assertEquals("VERIFICATION_DEADLINE_EXCEEDED", result.failureCode());
        assertEquals(java.util.List.of(3000L, 2000L), recordedSleeps);
    }

    private InfrastructureActionExecutionCommand buildCommand(OrganizationRole role, boolean trusted) {
        return new InfrastructureActionExecutionCommand(
                UUID.randomUUID(),
                orgId,
                connectionId,
                UUID.randomUUID(),
                UUID.randomUUID(),
                InfrastructureActionType.START_EC2_INSTANCE,
                resourceId,
                INSTANCE_ID,
                "EC2_INSTANCE",
                ACCOUNT_ID,
                REGION,
                Map.of(),
                new InfrastructureActionApprovalPolicy.ServerSideExecutionContext(
                        trusted,
                        trusted,
                        UUID.randomUUID(),
                        role,
                        trusted,
                        null,
                        InfrastructureActionStatus.VALIDATED_DRY_RUN,
                        UUID.randomUUID(),
                        null,
                        trusted,
                        OffsetDateTime.now()));
    }
}
