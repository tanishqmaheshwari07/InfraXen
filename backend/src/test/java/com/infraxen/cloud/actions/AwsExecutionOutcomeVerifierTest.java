package com.infraxen.cloud.actions;

import com.infraxen.cloud.actions.ReconciliationEvidence.ReconciliationOutcome;
import com.infraxen.cloud.entity.CloudConnection;
import com.infraxen.cloud.entity.InfrastructureActionExecution;
import com.infraxen.cloud.entity.InfrastructureActionRequest;
import com.infraxen.organization.entity.OrganizationRole;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import software.amazon.awssdk.auth.credentials.AwsSessionCredentials;
import software.amazon.awssdk.awscore.exception.AwsErrorDetails;
import software.amazon.awssdk.core.exception.SdkClientException;
import software.amazon.awssdk.http.SdkHttpResponse;
import software.amazon.awssdk.services.ec2.Ec2Client;
import software.amazon.awssdk.services.ec2.model.DescribeInstancesRequest;
import software.amazon.awssdk.services.ec2.model.DescribeInstancesResponse;
import software.amazon.awssdk.services.ec2.model.Ec2Exception;
import software.amazon.awssdk.services.ec2.model.Instance;
import software.amazon.awssdk.services.ec2.model.InstanceState;
import software.amazon.awssdk.services.ec2.model.InstanceStateName;
import software.amazon.awssdk.services.ec2.model.Reservation;
import software.amazon.awssdk.services.ec2.model.StartInstancesRequest;

import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class AwsExecutionOutcomeVerifierTest {

    private static final String ACCOUNT_ID = "123456789012";
    private static final String REGION = "us-east-1";
    private static final String INSTANCE_ID = "i-0123456789abcdef0";
    private static final String EXEC_ROLE = "arn:aws:iam::123456789012:role/InfraXenExecutionRole";

    private AwsExecutionCredentialProvider credentialProvider;
    private AwsActionExecutionProperties properties;
    private Ec2Client ec2Client;
    private AwsExecutionOutcomeVerifier verifier;

    private UUID orgId;
    private UUID connId;
    private UUID reqId;
    private UUID execId;
    private UUID resId;
    private UUID userId;
    private OffsetDateTime fixedNow;

    @BeforeEach
    void setUp() {
        credentialProvider = mock(AwsExecutionCredentialProvider.class);
        properties = new AwsActionExecutionProperties();
        ec2Client = mock(Ec2Client.class);
        fixedNow = OffsetDateTime.ofInstant(Instant.parse("2026-01-01T00:00:00Z"), ZoneOffset.UTC);

        verifier = new AwsExecutionOutcomeVerifier(
                credentialProvider,
                properties,
                (creds, region) -> ec2Client,
                Clock.fixed(fixedNow.toInstant(), ZoneOffset.UTC));

        orgId = UUID.randomUUID();
        connId = UUID.randomUUID();
        reqId = UUID.randomUUID();
        execId = UUID.randomUUID();
        resId = UUID.randomUUID();
        userId = UUID.randomUUID();

        when(credentialProvider.assumeExecutionCredentials(any(), any()))
                .thenReturn(new AwsExecutionCredentialProvider.ExecutionCredentials(
                        AwsSessionCredentials.create("ASIAKEY", "SECRET", "TOKEN"),
                        EXEC_ROLE,
                        "arn:aws:sts::123456789012:assumed-role/InfraXenExecutionRole/session",
                        ACCOUNT_ID));
    }

    @Test
    void confirmsSucceededWhenRunningAndAllProvenanceMatches() {
        CloudConnection conn = buildConnection();
        InfrastructureActionRequest req = buildRequest();
        InfrastructureActionExecutionSnapshot snap = buildSnapshot(conn, req);
        InfrastructureActionExecution exec = buildExecution(snap, InfrastructureActionExecutionStatus.UNKNOWN);

        when(ec2Client.describeInstances(any(DescribeInstancesRequest.class)))
                .thenReturn(describeResponse(ACCOUNT_ID, INSTANCE_ID, InstanceStateName.RUNNING));

        TrustedAwsReconciliationEvidence result = verifier.verifyStartEc2Outcome(exec, req, conn, snap);

        assertEquals(ReconciliationOutcome.CONFIRMED_SUCCEEDED, result.outcome());
        assertEquals("running", result.observedEc2State());
        assertEquals("AWS_EC2_DESCRIBE_INSTANCES", result.verificationSource());
        assertEquals(snap.canonicalDigest(), result.verifiedSnapshotDigest());
        assertTrue(result.matchesTarget(exec, conn, snap));
        verify(ec2Client, never()).startInstances(any(StartInstancesRequest.class));
    }

    @Test
    void preservesUnknownForStoppedPendingStoppingShuttingDownAndTerminated() {
        CloudConnection conn = buildConnection();
        InfrastructureActionRequest req = buildRequest();
        InfrastructureActionExecutionSnapshot snap = buildSnapshot(conn, req);
        InfrastructureActionExecution exec = buildExecution(snap, InfrastructureActionExecutionStatus.UNKNOWN);

        for (InstanceStateName state : new InstanceStateName[]{
                InstanceStateName.STOPPED,
                InstanceStateName.PENDING,
                InstanceStateName.STOPPING,
                InstanceStateName.SHUTTING_DOWN,
                InstanceStateName.TERMINATED
        }) {
            when(ec2Client.describeInstances(any(DescribeInstancesRequest.class)))
                    .thenReturn(describeResponse(ACCOUNT_ID, INSTANCE_ID, state));

            TrustedAwsReconciliationEvidence result = verifier.verifyStartEc2Outcome(exec, req, conn, snap);

            assertEquals(ReconciliationOutcome.STILL_UNCERTAIN, result.outcome());
            assertEquals("STATE_NOT_RUNNING", result.failureCode());
            assertEquals(state.toString(), result.observedEc2State());
        }
        verify(ec2Client, never()).startInstances(any(StartInstancesRequest.class));
    }

    @Test
    void preservesUnknownOnAccountMismatch() {
        CloudConnection conn = buildConnection();
        InfrastructureActionRequest req = buildRequest();
        InfrastructureActionExecutionSnapshot snap = buildSnapshot(conn, req);
        InfrastructureActionExecution exec = buildExecution(snap, InfrastructureActionExecutionStatus.UNKNOWN);
        exec.setAwsAccountId("999999999999");

        TrustedAwsReconciliationEvidence result = verifier.verifyStartEc2Outcome(exec, req, conn, snap);

        assertEquals(ReconciliationOutcome.STILL_UNCERTAIN, result.outcome());
        assertEquals("ACCOUNT_MISMATCH", result.failureCode());
        verifyNoInteractions(credentialProvider, ec2Client);
    }

    @Test
    void preservesUnknownOnRegionMismatch() {
        CloudConnection conn = buildConnection();
        InfrastructureActionRequest req = buildRequest();
        InfrastructureActionExecutionSnapshot snap = buildSnapshot(conn, req);
        InfrastructureActionExecution exec = buildExecution(snap, InfrastructureActionExecutionStatus.UNKNOWN);
        exec.setAwsRegion("us-west-2");

        TrustedAwsReconciliationEvidence result = verifier.verifyStartEc2Outcome(exec, req, conn, snap);

        assertEquals(ReconciliationOutcome.STILL_UNCERTAIN, result.outcome());
        assertEquals("REGION_MISMATCH", result.failureCode());
        verifyNoInteractions(credentialProvider, ec2Client);
    }

    @Test
    void preservesUnknownOnInstanceIdMismatch() {
        CloudConnection conn = buildConnection();
        InfrastructureActionRequest req = buildRequest();
        InfrastructureActionExecutionSnapshot snap = buildSnapshot(conn, req);
        InfrastructureActionExecution exec = buildExecution(snap, InfrastructureActionExecutionStatus.UNKNOWN);
        exec.setTargetExternalResourceId("i-aaaaaaaaaaaaaaaaa");

        TrustedAwsReconciliationEvidence result = verifier.verifyStartEc2Outcome(exec, req, conn, snap);

        assertEquals(ReconciliationOutcome.STILL_UNCERTAIN, result.outcome());
        assertEquals("IDENTITY_OR_TENANT_MISMATCH", result.failureCode());
        verifyNoInteractions(credentialProvider, ec2Client);
    }

    @Test
    void preservesUnknownWhenInstanceMissingOrAmbiguous() {
        CloudConnection conn = buildConnection();
        InfrastructureActionRequest req = buildRequest();
        InfrastructureActionExecutionSnapshot snap = buildSnapshot(conn, req);
        InfrastructureActionExecution exec = buildExecution(snap, InfrastructureActionExecutionStatus.UNKNOWN);

        when(ec2Client.describeInstances(any(DescribeInstancesRequest.class)))
                .thenReturn(DescribeInstancesResponse.builder().build());
        TrustedAwsReconciliationEvidence missing = verifier.verifyStartEc2Outcome(exec, req, conn, snap);
        assertEquals(ReconciliationOutcome.STILL_UNCERTAIN, missing.outcome());
        assertEquals("INSTANCE_NOT_FOUND", missing.failureCode());

        when(ec2Client.describeInstances(any(DescribeInstancesRequest.class)))
                .thenReturn(DescribeInstancesResponse.builder()
                        .reservations(Reservation.builder()
                                .ownerId(ACCOUNT_ID)
                                .instances(
                                        Instance.builder().instanceId(INSTANCE_ID)
                                                .state(InstanceState.builder().name(InstanceStateName.RUNNING).build()).build(),
                                        Instance.builder().instanceId(INSTANCE_ID)
                                                .state(InstanceState.builder().name(InstanceStateName.RUNNING).build()).build())
                                .build())
                        .build());
        TrustedAwsReconciliationEvidence ambiguous = verifier.verifyStartEc2Outcome(exec, req, conn, snap);
        assertEquals(ReconciliationOutcome.STILL_UNCERTAIN, ambiguous.outcome());
        assertEquals("AMBIGUOUS_INSTANCE", ambiguous.failureCode());
    }

    @Test
    void preservesUnknownOnAwsAccessDeniedTimeoutThrottlingAndUnexpectedError() {
        CloudConnection conn = buildConnection();
        InfrastructureActionRequest req = buildRequest();
        InfrastructureActionExecutionSnapshot snap = buildSnapshot(conn, req);
        InfrastructureActionExecution exec = buildExecution(snap, InfrastructureActionExecutionStatus.UNKNOWN);

        when(ec2Client.describeInstances(any(DescribeInstancesRequest.class)))
                .thenThrow(Ec2Exception.builder()
                        .statusCode(403)
                        .awsErrorDetails(AwsErrorDetails.builder()
                                .errorCode("UnauthorizedOperation")
                                .errorMessage("Denied")
                                .sdkHttpResponse(SdkHttpResponse.builder().statusCode(403).build())
                                .build())
                        .build());
        TrustedAwsReconciliationEvidence denied = verifier.verifyStartEc2Outcome(exec, req, conn, snap);
        assertEquals(ReconciliationOutcome.STILL_UNCERTAIN, denied.outcome());
        assertEquals("UnauthorizedOperation", denied.failureCode());

        when(ec2Client.describeInstances(any(DescribeInstancesRequest.class)))
                .thenThrow(Ec2Exception.builder()
                        .statusCode(429)
                        .awsErrorDetails(AwsErrorDetails.builder()
                                .errorCode("Throttling")
                                .errorMessage("Rate exceeded")
                                .build())
                        .build());
        TrustedAwsReconciliationEvidence throttled = verifier.verifyStartEc2Outcome(exec, req, conn, snap);
        assertEquals(ReconciliationOutcome.STILL_UNCERTAIN, throttled.outcome());
        assertEquals("Throttling", throttled.failureCode());

        when(ec2Client.describeInstances(any(DescribeInstancesRequest.class)))
                .thenThrow(SdkClientException.create("Connection timed out"));
        TrustedAwsReconciliationEvidence networkErr = verifier.verifyStartEc2Outcome(exec, req, conn, snap);
        assertEquals(ReconciliationOutcome.STILL_UNCERTAIN, networkErr.outcome());
        assertEquals("VERIFICATION_ERROR", networkErr.failureCode());
    }

    @Test
    void preservesUnknownOnSnapshotDigestMismatchWrongActionTypeAndNonUnknownExecution() {
        CloudConnection conn = buildConnection();
        InfrastructureActionRequest req = buildRequest();
        InfrastructureActionExecutionSnapshot snap = buildSnapshot(conn, req);
        InfrastructureActionExecution exec = buildExecution(snap, InfrastructureActionExecutionStatus.UNKNOWN);

        InfrastructureActionExecutionSnapshot tampered = new InfrastructureActionExecutionSnapshot(
                snap.snapshotVersion(),
                snap.organizationId(),
                snap.cloudConnectionId(),
                snap.actionRequestId(),
                snap.actionType(),
                snap.targetResourceId(),
                snap.targetExternalResourceId(),
                snap.targetResourceType(),
                snap.approvedParameters(),
                snap.requestedByUserId(),
                snap.approvedByUserId(),
                snap.approvedAt(),
                snap.requestExpiresAt(),
                snap.inventorySyncedAt(),
                "0".repeat(64),
                snap.snapshotCreatedAt()
        );
        TrustedAwsReconciliationEvidence digestErr = verifier.verifyStartEc2Outcome(exec, req, conn, tampered);
        assertEquals(ReconciliationOutcome.STILL_UNCERTAIN, digestErr.outcome());
        assertEquals("SNAPSHOT_DIGEST_MISMATCH", digestErr.failureCode());

        exec.setActionType(InfrastructureActionType.STOP_EC2_INSTANCE);
        TrustedAwsReconciliationEvidence wrongType = verifier.verifyStartEc2Outcome(exec, req, conn, snap);
        assertEquals(ReconciliationOutcome.STILL_UNCERTAIN, wrongType.outcome());
        assertEquals("UNSUPPORTED_VERIFICATION_ACTION_TYPE", wrongType.failureCode());

        exec.setActionType(InfrastructureActionType.START_EC2_INSTANCE);
        exec.setExecutionStatus(InfrastructureActionExecutionStatus.RUNNING);
        TrustedAwsReconciliationEvidence notUnknown = verifier.verifyStartEc2Outcome(exec, req, conn, snap);
        assertEquals(ReconciliationOutcome.STILL_UNCERTAIN, notUnknown.outcome());
        assertEquals("EXECUTION_NOT_UNKNOWN", notUnknown.failureCode());
        assertFalse(notUnknown.matchesTarget(exec, conn, tampered));
    }

    @Test
    void rejectsMalformedEmptyAndNullAccountIdsBeforeDescribeInstances() {
        CloudConnection conn = buildConnection();
        InfrastructureActionRequest req = buildRequest();
        InfrastructureActionExecutionSnapshot snap = buildSnapshot(conn, req);
        InfrastructureActionExecution exec = buildExecution(snap, InfrastructureActionExecutionStatus.UNKNOWN);

        for (String invalidAccount : new String[]{"12345678901", "1234567890123", "12345678901a", "", null}) {
            exec.setAwsAccountId(invalidAccount);
            conn.setAccountId(invalidAccount);

            TrustedAwsReconciliationEvidence result = verifier.verifyStartEc2Outcome(exec, req, conn, snap);

            assertEquals(ReconciliationOutcome.STILL_UNCERTAIN, result.outcome());
            assertEquals("ACCOUNT_MISMATCH", result.failureCode());
            assertNull(result.verifiedAt());
        }
        verifyNoInteractions(credentialProvider, ec2Client);
    }

    @Test
    void capturesObservationTimestampAfterDescribeInstancesResponseAndOmitsOnFailureOrAmbiguity() {
        java.util.concurrent.atomic.AtomicReference<Instant> currentInstant =
                new java.util.concurrent.atomic.AtomicReference<>(fixedNow.toInstant());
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
                return currentInstant.get();
            }
        };

        AwsExecutionOutcomeVerifier advancingVerifier = new AwsExecutionOutcomeVerifier(
                credentialProvider,
                properties,
                (creds, region) -> ec2Client,
                advancingClock);

        CloudConnection conn = buildConnection();
        InfrastructureActionRequest req = buildRequest();
        InfrastructureActionExecutionSnapshot snap = buildSnapshot(conn, req);
        InfrastructureActionExecution exec = buildExecution(snap, InfrastructureActionExecutionStatus.UNKNOWN);

        Instant responseTime = fixedNow.toInstant().plusSeconds(12);
        when(ec2Client.describeInstances(any(DescribeInstancesRequest.class))).thenAnswer(inv -> {
            currentInstant.set(responseTime);
            return describeResponse(ACCOUNT_ID, INSTANCE_ID, InstanceStateName.RUNNING);
        });

        TrustedAwsReconciliationEvidence ok = advancingVerifier.verifyStartEc2Outcome(exec, req, conn, snap);
        assertEquals(ReconciliationOutcome.CONFIRMED_SUCCEEDED, ok.outcome());
        assertEquals(OffsetDateTime.ofInstant(responseTime, ZoneOffset.UTC), ok.verifiedAt());

        when(ec2Client.describeInstances(any(DescribeInstancesRequest.class)))
                .thenThrow(SdkClientException.create("Network timeout"));
        TrustedAwsReconciliationEvidence failed = advancingVerifier.verifyStartEc2Outcome(exec, req, conn, snap);
        assertEquals(ReconciliationOutcome.STILL_UNCERTAIN, failed.outcome());
        assertNull(failed.verifiedAt());

        when(ec2Client.describeInstances(any(DescribeInstancesRequest.class)))
                .thenReturn(DescribeInstancesResponse.builder().build());
        TrustedAwsReconciliationEvidence missing = advancingVerifier.verifyStartEc2Outcome(exec, req, conn, snap);
        assertEquals(ReconciliationOutcome.STILL_UNCERTAIN, missing.outcome());
        assertNull(missing.verifiedAt());
    }

    @Test
    void trustedEvidenceClassIsFinalWithPrivateConstructorAndPackagePrivateFactory() throws Exception {
        Class<?> clazz = TrustedAwsReconciliationEvidence.class;
        assertTrue(Modifier.isFinal(clazz.getModifiers()), "TrustedAwsReconciliationEvidence must be final");

        Constructor<?>[] constructors = clazz.getDeclaredConstructors();
        assertTrue(constructors.length > 0);
        for (Constructor<?> constructor : constructors) {
            assertTrue(Modifier.isPrivate(constructor.getModifiers()),
                    "All constructors of TrustedAwsReconciliationEvidence must be private");
        }

        Method factory = null;
        for (Method m : clazz.getDeclaredMethods()) {
            if ("verified".equals(m.getName())) {
                factory = m;
                break;
            }
        }
        assertTrue(factory != null, "Package-private verified() factory must exist");
        assertFalse(Modifier.isPublic(factory.getModifiers()), "verified() factory must not be public");
        assertFalse(Modifier.isProtected(factory.getModifiers()), "verified() factory must not be protected");
        assertFalse(Modifier.isPrivate(factory.getModifiers()), "verified() factory must be package-private");
    }

    @Test
    void matchesTargetRejectsMismatchedExecutionOrganizationConnectionTargetAccountRegionOrDigest() {
        CloudConnection conn = buildConnection();
        InfrastructureActionRequest req = buildRequest();
        InfrastructureActionExecutionSnapshot snap = buildSnapshot(conn, req);
        InfrastructureActionExecution exec = buildExecution(snap, InfrastructureActionExecutionStatus.UNKNOWN);

        when(ec2Client.describeInstances(any(DescribeInstancesRequest.class)))
                .thenReturn(describeResponse(ACCOUNT_ID, INSTANCE_ID, InstanceStateName.RUNNING));

        TrustedAwsReconciliationEvidence evidence = verifier.verifyStartEc2Outcome(exec, req, conn, snap);
        assertTrue(evidence.matchesTarget(exec, conn, snap));

        InfrastructureActionExecution wrongExecId = buildExecution(snap, InfrastructureActionExecutionStatus.UNKNOWN);
        wrongExecId.setId(UUID.randomUUID());
        assertFalse(evidence.matchesTarget(wrongExecId, conn, snap));

        InfrastructureActionExecution wrongOrg = buildExecution(snap, InfrastructureActionExecutionStatus.UNKNOWN);
        wrongOrg.setOrganizationId(UUID.randomUUID());
        assertFalse(evidence.matchesTarget(wrongOrg, conn, snap));

        InfrastructureActionExecution wrongConn = buildExecution(snap, InfrastructureActionExecutionStatus.UNKNOWN);
        wrongConn.setCloudConnectionId(UUID.randomUUID());
        assertFalse(evidence.matchesTarget(wrongConn, conn, snap));

        InfrastructureActionExecution wrongTarget = buildExecution(snap, InfrastructureActionExecutionStatus.UNKNOWN);
        wrongTarget.setTargetExternalResourceId("i-99999999999999999");
        assertFalse(evidence.matchesTarget(wrongTarget, conn, snap));

        InfrastructureActionExecution wrongAccount = buildExecution(snap, InfrastructureActionExecutionStatus.UNKNOWN);
        wrongAccount.setAwsAccountId("999999999999");
        assertFalse(evidence.matchesTarget(wrongAccount, conn, snap));

        InfrastructureActionExecution wrongRegion = buildExecution(snap, InfrastructureActionExecutionStatus.UNKNOWN);
        wrongRegion.setAwsRegion("us-west-2");
        assertFalse(evidence.matchesTarget(wrongRegion, conn, snap));

        InfrastructureActionExecution wrongDigest = buildExecution(snap, InfrastructureActionExecutionStatus.UNKNOWN);
        wrongDigest.setSnapshotDigest("0".repeat(64));
        assertFalse(evidence.matchesTarget(wrongDigest, conn, snap));
    }

    private DescribeInstancesResponse describeResponse(String ownerId, String instanceId, InstanceStateName stateName) {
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
        CloudConnection conn = new CloudConnection();
        conn.setId(connId);
        conn.setOrganizationId(orgId);
        conn.setProvider("AWS");
        conn.setAccountId(ACCOUNT_ID);
        conn.setRegion(REGION);
        conn.setExternalId("ext-123");
        conn.setRoleArn("arn:aws:iam::123456789012:role/InfraXenReadOnlyRole");
        conn.setLastSuccessfulSyncAt(fixedNow.minusMinutes(5));
        return conn;
    }

    private InfrastructureActionRequest buildRequest() {
        InfrastructureActionRequest req = new InfrastructureActionRequest();
        req.setId(reqId);
        req.setOrganizationId(orgId);
        req.setCloudConnectionId(connId);
        req.setActionType(InfrastructureActionType.START_EC2_INSTANCE);
        req.setTargetResourceId(resId);
        req.setTargetExternalResourceId(INSTANCE_ID);
        req.setTargetResourceType("EC2_INSTANCE");
        req.setLifecycleStatus(InfrastructureActionLifecycleStatus.PLANNED);
        req.setApprovalRequired(false);
        req.setApprovalStatus(InfrastructureActionApprovalStatus.NOT_REQUIRED);
        req.setRequestedByUserId(userId);
        req.setDecidedByUserId(UUID.randomUUID());
        req.setDecidedAt(fixedNow.minusMinutes(2));
        req.setExpiresAt(fixedNow.plusMinutes(30));
        req.setMinimumExecutorRole(OrganizationRole.ADMIN);
        return req;
    }

    private InfrastructureActionExecutionSnapshot buildSnapshot(CloudConnection conn, InfrastructureActionRequest req) {
        InfrastructureActionRegistry registry = new InfrastructureActionRegistry();
        InfrastructureActionDescriptor descriptor = registry.findDescriptor(InfrastructureActionType.START_EC2_INSTANCE.name())
                .orElseThrow();
        return InfrastructureActionExecutionSnapshot.fromPersistedRequest(
                req,
                descriptor,
                new InfrastructureActionParameterSanitizer(),
                conn,
                fixedNow.minusMinutes(1)
        );
    }

    private InfrastructureActionExecution buildExecution(
            InfrastructureActionExecutionSnapshot snap,
            InfrastructureActionExecutionStatus status) {
        InfrastructureActionExecution exec = new InfrastructureActionExecution();
        exec.setId(execId);
        exec.setOrganizationId(orgId);
        exec.setCloudConnectionId(connId);
        exec.setActionRequestId(reqId);
        exec.setTriggeredByUserId(userId);
        exec.setIdempotencyKey("verify-idem-key");
        exec.setActionType(InfrastructureActionType.START_EC2_INSTANCE);
        exec.setTargetResourceId(resId);
        exec.setTargetExternalResourceId(INSTANCE_ID);
        exec.setTargetResourceType("EC2_INSTANCE");
        exec.setAwsAccountId(ACCOUNT_ID);
        exec.setAwsRegion(REGION);
        exec.setSnapshotVersion(snap.snapshotVersion());
        exec.setSnapshotDigest(snap.canonicalDigest());
        exec.setApprovedParametersSnapshot(Map.of());
        exec.setExecutionStatus(status);
        exec.setCreatedAt(snap.snapshotCreatedAt());
        return exec;
    }
}
