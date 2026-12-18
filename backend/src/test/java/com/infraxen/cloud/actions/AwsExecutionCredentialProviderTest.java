package com.infraxen.cloud.actions;

import com.infraxen.cloud.config.AwsDiscoveryProperties;
import com.infraxen.cloud.entity.CloudConnection;
import com.infraxen.organization.entity.OrganizationRole;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.sts.StsClient;
import software.amazon.awssdk.services.sts.model.AssumeRoleRequest;
import software.amazon.awssdk.services.sts.model.AssumeRoleResponse;
import software.amazon.awssdk.services.sts.model.AssumedRoleUser;
import software.amazon.awssdk.services.sts.model.Credentials;
import software.amazon.awssdk.services.sts.model.GetCallerIdentityResponse;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class AwsExecutionCredentialProviderTest {

    private static final String ACCOUNT_ID = "123456789012";
    private static final String READ_ONLY_ROLE = "arn:aws:iam::123456789012:role/InfraXenReadOnlyRole";
    private static final String EXEC_ROLE = "arn:aws:iam::123456789012:role/InfraXenExecutionRole";

    private StsClient baseStsClient;
    private StsClient verifyStsClient;
    private ExecutionBootstrapStsClientFactory bootstrapStsClientFactory;
    private AwsActionExecutionProperties properties;
    private AwsExecutionCredentialProvider provider;
    private UUID orgId;
    private UUID connectionId;
    private UUID executionId;

    @BeforeEach
    void setUp() {
        baseStsClient = mock(StsClient.class);
        verifyStsClient = mock(StsClient.class);
        bootstrapStsClientFactory = mock(ExecutionBootstrapStsClientFactory.class);
        properties = new AwsActionExecutionProperties();
        when(bootstrapStsClientFactory.createBootstrapStsClient(any(), any())).thenReturn(baseStsClient);
        provider = new AwsExecutionCredentialProvider(
                bootstrapStsClientFactory,
                properties,
                (creds, region) -> verifyStsClient);
        orgId = UUID.randomUUID();
        connectionId = UUID.randomUUID();
        executionId = UUID.randomUUID();
    }

    @Test
    void assumesDedicatedExecutionRoleAndVerifiesCallerIdentity() {
        properties.setConnectionExecutionRoleArns(Map.of(connectionId, EXEC_ROLE));
        CloudConnection connection = buildConnection("ext-123", READ_ONLY_ROLE);

        when(baseStsClient.assumeRole(any(AssumeRoleRequest.class))).thenReturn(
                AssumeRoleResponse.builder()
                        .credentials(Credentials.builder()
                                .accessKeyId("ASIAEXAMPLEKEY")
                                .secretAccessKey("secret-example")
                                .sessionToken("token-example")
                                .expiration(Instant.now().plusSeconds(900))
                                .build())
                        .assumedRoleUser(AssumedRoleUser.builder()
                                .arn("arn:aws:sts::123456789012:assumed-role/InfraXenExecutionRole/infraxen-exec")
                                .build())
                        .build());
        when(verifyStsClient.getCallerIdentity()).thenReturn(
                GetCallerIdentityResponse.builder().account(ACCOUNT_ID).build());

        AwsExecutionCredentialProvider.ExecutionCredentials result =
                provider.assumeExecutionCredentials(buildCommand(), connection);

        assertNotNull(result.sessionCredentials());
        assertEquals("ASIAEXAMPLEKEY", result.sessionCredentials().accessKeyId());
        assertEquals(EXEC_ROLE, result.executionRoleArn());
        assertEquals(ACCOUNT_ID, result.verifiedAccountId());
        verify(baseStsClient).assumeRole(any(AssumeRoleRequest.class));
        verify(verifyStsClient).getCallerIdentity();
    }

    @Test
    void failsClosedWhenNoExecutionRoleConfiguredWithoutFallingBackToReadOnlyRole() {
        CloudConnection connection = buildConnection("ext-123", READ_ONLY_ROLE);

        AwsExecutionCredentialProvider.ExecutionCredentialException ex = assertThrows(
                AwsExecutionCredentialProvider.ExecutionCredentialException.class,
                () -> provider.assumeExecutionCredentials(buildCommand(), connection));

        assertEquals("EXECUTION_ROLE_NOT_CONFIGURED", ex.getErrorCode());
        verifyNoInteractions(baseStsClient, verifyStsClient);
    }

    @Test
    void rejectsExecutionRoleThatMatchesReadOnlyRole() {
        properties.setConnectionExecutionRoleArns(Map.of(connectionId, READ_ONLY_ROLE));
        CloudConnection connection = buildConnection("ext-123", READ_ONLY_ROLE);

        AwsExecutionCredentialProvider.ExecutionCredentialException ex = assertThrows(
                AwsExecutionCredentialProvider.ExecutionCredentialException.class,
                () -> provider.assumeExecutionCredentials(buildCommand(), connection));

        assertEquals("READ_ONLY_ROLE_REJECTED", ex.getErrorCode());
        verifyNoInteractions(baseStsClient, verifyStsClient);
    }

    @Test
    void rejectsExecutionRoleWithReadOnlyInName() {
        properties.setDefaultExecutionRoleArn("arn:aws:iam::123456789012:role/CustomReadOnlyRole");
        CloudConnection connection = buildConnection("ext-123", READ_ONLY_ROLE);

        AwsExecutionCredentialProvider.ExecutionCredentialException ex = assertThrows(
                AwsExecutionCredentialProvider.ExecutionCredentialException.class,
                () -> provider.assumeExecutionCredentials(buildCommand(), connection));

        assertEquals("READ_ONLY_ROLE_REJECTED", ex.getErrorCode());
        verifyNoInteractions(baseStsClient, verifyStsClient);
    }

    @Test
    void rejectsExecutionRoleFromDifferentAwsAccount() {
        properties.setConnectionExecutionRoleArns(
                Map.of(connectionId, "arn:aws:iam::999999999999:role/InfraXenExecutionRole"));
        CloudConnection connection = buildConnection("ext-123", READ_ONLY_ROLE);

        AwsExecutionCredentialProvider.ExecutionCredentialException ex = assertThrows(
                AwsExecutionCredentialProvider.ExecutionCredentialException.class,
                () -> provider.assumeExecutionCredentials(buildCommand(), connection));

        assertEquals("EXECUTION_ROLE_ACCOUNT_MISMATCH", ex.getErrorCode());
        verifyNoInteractions(baseStsClient, verifyStsClient);
    }

    @Test
    void rejectsWhenCallerIdentityAccountMismatches() {
        properties.setConnectionExecutionRoleArns(Map.of(connectionId, EXEC_ROLE));
        CloudConnection connection = buildConnection("ext-123", READ_ONLY_ROLE);

        when(baseStsClient.assumeRole(any(AssumeRoleRequest.class))).thenReturn(
                AssumeRoleResponse.builder()
                        .credentials(Credentials.builder()
                                .accessKeyId("ASIAEXAMPLEKEY")
                                .secretAccessKey("secret-example")
                                .sessionToken("token-example")
                                .expiration(Instant.now().plusSeconds(900))
                                .build())
                        .assumedRoleUser(AssumedRoleUser.builder()
                                .arn("arn:aws:sts::123456789012:assumed-role/InfraXenExecutionRole/infraxen-exec")
                                .build())
                        .build());
        when(verifyStsClient.getCallerIdentity()).thenReturn(
                GetCallerIdentityResponse.builder().account("999999999999").build());

        AwsExecutionCredentialProvider.ExecutionCredentialException ex = assertThrows(
                AwsExecutionCredentialProvider.ExecutionCredentialException.class,
                () -> provider.assumeExecutionCredentials(buildCommand(), connection));

        assertEquals("CALLER_IDENTITY_ACCOUNT_MISMATCH", ex.getErrorCode());
    }

    @Test
    void rejectsMissingExternalId() {
        properties.setConnectionExecutionRoleArns(Map.of(connectionId, EXEC_ROLE));
        CloudConnection connection = buildConnection(" ", READ_ONLY_ROLE);

        AwsExecutionCredentialProvider.ExecutionCredentialException ex = assertThrows(
                AwsExecutionCredentialProvider.ExecutionCredentialException.class,
                () -> provider.assumeExecutionCredentials(buildCommand(), connection));

        assertEquals("EXECUTION_EXTERNAL_ID_MISSING", ex.getErrorCode());
        verifyNoInteractions(baseStsClient, verifyStsClient);
    }

    @Test
    void failsClosedWhenBootstrapCredentialsAreMissingWithoutDefaultCredentialsFallback() {
        AwsActionExecutionProperties unconfiguredProps = new AwsActionExecutionProperties();
        unconfiguredProps.setConnectionExecutionRoleArns(Map.of(connectionId, EXEC_ROLE));
        ExecutionBootstrapStsClientFactory realFactory = new ExecutionBootstrapStsClientFactory();
        AwsExecutionCredentialProvider realProvider = new AwsExecutionCredentialProvider(
                realFactory,
                unconfiguredProps,
                (creds, region) -> verifyStsClient);

        CloudConnection connection = buildConnection("ext-123", READ_ONLY_ROLE);

        AwsExecutionCredentialProvider.ExecutionCredentialException ex = assertThrows(
                AwsExecutionCredentialProvider.ExecutionCredentialException.class,
                () -> realProvider.assumeExecutionCredentials(buildCommand(), connection));

        assertEquals("BOOTSTRAP_CREDENTIALS_MISSING", ex.getErrorCode());
        verifyNoInteractions(verifyStsClient);
    }

    @Test
    void explicitBootstrapCredentialsBuildStaticStsClientWithoutDefaultProvider() {
        AwsActionExecutionProperties explicitProps = new AwsActionExecutionProperties();
        explicitProps.setBootstrapAccessKeyId("AKIATESTBOOTSTRAP");
        explicitProps.setBootstrapSecretAccessKey("secretBootstrapKey");
        explicitProps.setBootstrapSessionToken("sessionTokenBootstrap");
        explicitProps.setBootstrapRegion("us-east-1");

        ExecutionBootstrapStsClientFactory realFactory = new ExecutionBootstrapStsClientFactory();
        try (StsClient client = realFactory.createBootstrapStsClient(explicitProps, Region.US_WEST_2)) {
            assertNotNull(client);
            assertEquals(Region.US_EAST_1, client.serviceClientConfiguration().region());
            var resolvedCreds = client.serviceClientConfiguration().credentialsProvider().resolveIdentity().join();
            assertEquals("AKIATESTBOOTSTRAP", resolvedCreds.accessKeyId());
        }
    }

    @Test
    void rejectsHyphenatedAndUnderscoredReadOnlyRoleNames() {
        CloudConnection connection = buildConnection("ext-123", READ_ONLY_ROLE);

        properties.setDefaultExecutionRoleArn("arn:aws:iam::123456789012:role/InfraXen-Read-Only-Role");
        AwsExecutionCredentialProvider.ExecutionCredentialException hyphenEx = assertThrows(
                AwsExecutionCredentialProvider.ExecutionCredentialException.class,
                () -> provider.assumeExecutionCredentials(buildCommand(), connection));
        assertEquals("READ_ONLY_ROLE_REJECTED", hyphenEx.getErrorCode());

        properties.setDefaultExecutionRoleArn("arn:aws:iam::123456789012:role/custom_read_only_exec");
        AwsExecutionCredentialProvider.ExecutionCredentialException underscoreEx = assertThrows(
                AwsExecutionCredentialProvider.ExecutionCredentialException.class,
                () -> provider.assumeExecutionCredentials(buildCommand(), connection));
        assertEquals("READ_ONLY_ROLE_REJECTED", underscoreEx.getErrorCode());
    }

    @Test
    void temporaryAsiaBootstrapKeyWithoutSessionTokenFailsClosed() {
        AwsActionExecutionProperties props = new AwsActionExecutionProperties();
        props.setBootstrapAccessKeyId("ASIATEMPKEY123456789");
        props.setBootstrapSecretAccessKey("tempSecretValue");

        ExecutionBootstrapStsClientFactory realFactory = new ExecutionBootstrapStsClientFactory();
        AwsExecutionCredentialProvider.ExecutionCredentialException ex = assertThrows(
                AwsExecutionCredentialProvider.ExecutionCredentialException.class,
                () -> realFactory.createBootstrapStsClient(props, Region.US_EAST_1));
        assertEquals("BOOTSTRAP_SESSION_TOKEN_MISSING", ex.getErrorCode());
    }

    @Test
    void webIdentityModeFailsClosedWithoutConfigAndBuildsClientWhenConfigured() throws Exception {
        ExecutionBootstrapStsClientFactory realFactory = new ExecutionBootstrapStsClientFactory();
        AwsActionExecutionProperties props = new AwsActionExecutionProperties();
        props.setBootstrapCredentialMode(AwsActionExecutionProperties.BootstrapCredentialMode.WEB_IDENTITY_TOKEN);

        AwsExecutionCredentialProvider.ExecutionCredentialException missingEx = assertThrows(
                AwsExecutionCredentialProvider.ExecutionCredentialException.class,
                () -> realFactory.createBootstrapStsClient(props, Region.US_EAST_1));
        assertEquals("WEB_IDENTITY_CONFIG_MISSING", missingEx.getErrorCode());

        props.setWebIdentityRoleArn("arn:aws:iam::123456789012:role/InfraXenIrSaBootstrap");
        props.setWebIdentityTokenFile("/nonexistent/oidc/token");
        AwsExecutionCredentialProvider.ExecutionCredentialException fileEx = assertThrows(
                AwsExecutionCredentialProvider.ExecutionCredentialException.class,
                () -> realFactory.createBootstrapStsClient(props, Region.US_EAST_1));
        assertEquals("WEB_IDENTITY_TOKEN_FILE_INVALID", fileEx.getErrorCode());

        Path tempToken = Files.createTempFile("infraxen-oidc", ".jwt");
        try {
            Files.writeString(tempToken, "eyJhbGciOiJSUzI1NiJ9.eyJzdWIiOiJpcnNhIn0.sig");
            props.setWebIdentityTokenFile(tempToken.toString());
            try (StsClient client = realFactory.createBootstrapStsClient(props, Region.US_EAST_1)) {
                assertNotNull(client);
                assertEquals(Region.US_EAST_1, client.serviceClientConfiguration().region());
            }
        } finally {
            Files.deleteIfExists(tempToken);
        }
    }

    @Test
    void redactsSecretPatternsInCredentialExceptionMessages() {
        properties.setConnectionExecutionRoleArns(Map.of(connectionId, EXEC_ROLE));
        CloudConnection connection = buildConnection("ext-123", READ_ONLY_ROLE);
        when(baseStsClient.assumeRole(any(AssumeRoleRequest.class)))
                .thenThrow(new RuntimeException("STS denied access_key_id=AKIAIOSFODNN7EXAMPLE secret=leakedSecret"));

        AwsExecutionCredentialProvider.ExecutionCredentialException ex = assertThrows(
                AwsExecutionCredentialProvider.ExecutionCredentialException.class,
                () -> provider.assumeExecutionCredentials(buildCommand(), connection));
        assertEquals("STS_ASSUME_ROLE_FAILED", ex.getErrorCode());
        assertEquals(false, ex.getMessage().contains("AKIAIOSFODNN7EXAMPLE"));
        assertEquals(false, ex.getMessage().contains("leakedSecret"));
    }

    @Test
    void rejectsMissingMalformedAndMismatchedAssumedRoleUserArnAndSupportsRolePaths() {
        properties.setConnectionExecutionRoleArns(Map.of(connectionId, EXEC_ROLE));
        CloudConnection connection = buildConnection("ext-123", READ_ONLY_ROLE);

        // 1. Missing assumedRoleUser ARN -> ASSUMED_ROLE_ARN_MISSING
        when(baseStsClient.assumeRole(any(AssumeRoleRequest.class))).thenReturn(
                AssumeRoleResponse.builder()
                        .credentials(Credentials.builder()
                                .accessKeyId("ASIAEXAMPLEKEY")
                                .secretAccessKey("secret-example")
                                .sessionToken("token-example")
                                .expiration(Instant.now().plusSeconds(900))
                                .build())
                        .build());
        AwsExecutionCredentialProvider.ExecutionCredentialException missingEx = assertThrows(
                AwsExecutionCredentialProvider.ExecutionCredentialException.class,
                () -> provider.assumeExecutionCredentials(buildCommand(), connection));
        assertEquals("ASSUMED_ROLE_ARN_MISSING", missingEx.getErrorCode());

        // 2. Malformed assumedRoleUser ARN -> INVALID_ASSUMED_ROLE_ARN
        when(baseStsClient.assumeRole(any(AssumeRoleRequest.class))).thenReturn(
                AssumeRoleResponse.builder()
                        .credentials(Credentials.builder()
                                .accessKeyId("ASIAEXAMPLEKEY")
                                .secretAccessKey("secret-example")
                                .sessionToken("token-example")
                                .expiration(Instant.now().plusSeconds(900))
                                .build())
                        .assumedRoleUser(AssumedRoleUser.builder().arn("not-an-sts-arn").build())
                        .build());
        AwsExecutionCredentialProvider.ExecutionCredentialException malformedEx = assertThrows(
                AwsExecutionCredentialProvider.ExecutionCredentialException.class,
                () -> provider.assumeExecutionCredentials(buildCommand(), connection));
        assertEquals("INVALID_ASSUMED_ROLE_ARN", malformedEx.getErrorCode());

        // 3. Account mismatch in assumedRoleUser ARN -> ASSUMED_ROLE_ACCOUNT_MISMATCH
        when(baseStsClient.assumeRole(any(AssumeRoleRequest.class))).thenReturn(
                AssumeRoleResponse.builder()
                        .credentials(Credentials.builder()
                                .accessKeyId("ASIAEXAMPLEKEY")
                                .secretAccessKey("secret-example")
                                .sessionToken("token-example")
                                .expiration(Instant.now().plusSeconds(900))
                                .build())
                        .assumedRoleUser(AssumedRoleUser.builder()
                                .arn("arn:aws:sts::999999999999:assumed-role/InfraXenExecutionRole/infraxen-exec")
                                .build())
                        .build());
        AwsExecutionCredentialProvider.ExecutionCredentialException acctEx = assertThrows(
                AwsExecutionCredentialProvider.ExecutionCredentialException.class,
                () -> provider.assumeExecutionCredentials(buildCommand(), connection));
        assertEquals("ASSUMED_ROLE_ACCOUNT_MISMATCH", acctEx.getErrorCode());

        // 4. Role name mismatch in assumedRoleUser ARN -> ASSUMED_ROLE_NAME_MISMATCH
        when(baseStsClient.assumeRole(any(AssumeRoleRequest.class))).thenReturn(
                AssumeRoleResponse.builder()
                        .credentials(Credentials.builder()
                                .accessKeyId("ASIAEXAMPLEKEY")
                                .secretAccessKey("secret-example")
                                .sessionToken("token-example")
                                .expiration(Instant.now().plusSeconds(900))
                                .build())
                        .assumedRoleUser(AssumedRoleUser.builder()
                                .arn("arn:aws:sts::123456789012:assumed-role/UnexpectedOtherRole/infraxen-exec")
                                .build())
                        .build());
        AwsExecutionCredentialProvider.ExecutionCredentialException nameEx = assertThrows(
                AwsExecutionCredentialProvider.ExecutionCredentialException.class,
                () -> provider.assumeExecutionCredentials(buildCommand(), connection));
        assertEquals("ASSUMED_ROLE_NAME_MISMATCH", nameEx.getErrorCode());

        // 5. Legitimate IAM role with path suffix matches stripped STS assumed-role name
        properties.setConnectionExecutionRoleArns(
                Map.of(connectionId, "arn:aws:iam::123456789012:role/platform/prod/InfraXenExecutionRole"));
        when(baseStsClient.assumeRole(any(AssumeRoleRequest.class))).thenReturn(
                AssumeRoleResponse.builder()
                        .credentials(Credentials.builder()
                                .accessKeyId("ASIAEXAMPLEKEY")
                                .secretAccessKey("secret-example")
                                .sessionToken("token-example")
                                .expiration(Instant.now().plusSeconds(900))
                                .build())
                        .assumedRoleUser(AssumedRoleUser.builder()
                                .arn("arn:aws:sts::123456789012:assumed-role/InfraXenExecutionRole/infraxen-exec")
                                .build())
                        .build());
        when(verifyStsClient.getCallerIdentity()).thenReturn(
                GetCallerIdentityResponse.builder().account(ACCOUNT_ID).build());
        var pathed = provider.assumeExecutionCredentials(buildCommand(), connection);
        assertEquals(ACCOUNT_ID, pathed.verifiedAccountId());
    }

    @Test
    void executionCredentialProvider_doesNotDependOnDiscoveryProperties() {
        AwsDiscoveryProperties discoveryProps = new AwsDiscoveryProperties();
        discoveryProps.setAccessKeyId("AKIADISCOVERYONLY123");
        discoveryProps.setSecretAccessKey("discovery-secret-only");

        AwsActionExecutionProperties unconfiguredExecProps = new AwsActionExecutionProperties();
        AwsExecutionCredentialProvider isolatedProvider = new AwsExecutionCredentialProvider(
                new ExecutionBootstrapStsClientFactory(),
                unconfiguredExecProps
        );

        CloudConnection connection = buildConnection("ext-123", READ_ONLY_ROLE);
        AwsExecutionCredentialProvider.ExecutionCredentialException ex = assertThrows(
                AwsExecutionCredentialProvider.ExecutionCredentialException.class,
                () -> isolatedProvider.assumeExecutionCredentials(buildCommand(), connection)
        );
        assertEquals("EXECUTION_ROLE_NOT_CONFIGURED", ex.getErrorCode());
    }

    private CloudConnection buildConnection(String externalId, String readOnlyRoleArn) {
        CloudConnection connection = new CloudConnection();
        connection.setId(connectionId);
        connection.setOrganizationId(orgId);
        connection.setProvider("AWS");
        connection.setAccountId(ACCOUNT_ID);
        connection.setRegion("us-east-1");
        connection.setExternalId(externalId);
        connection.setRoleArn(readOnlyRoleArn);
        return connection;
    }

    @Test
    void stsAndCallerIdentityFailures_omitRawSdkCauseAndSanitizeSensitiveValues() {
        CloudConnection connection = buildConnection("ext-secret-999", READ_ONLY_ROLE);
        properties.setDefaultExecutionRoleArn(EXEC_ROLE);

        when(baseStsClient.assumeRole(any(AssumeRoleRequest.class)))
                .thenThrow(new RuntimeException("STS denied externalId=ext-secret-999 sessionToken=tok-abc"));

        AwsExecutionCredentialProvider.ExecutionCredentialException assumeEx = assertThrows(
                AwsExecutionCredentialProvider.ExecutionCredentialException.class,
                () -> provider.assumeExecutionCredentials(buildCommand(), connection));
        assertEquals("STS_ASSUME_ROLE_FAILED", assumeEx.getErrorCode());
        assertNull(assumeEx.getCause());
        assertFalse(assumeEx.getMessage().contains("ext-secret-999"));
        assertFalse(assumeEx.getMessage().contains("tok-abc"));

        when(baseStsClient.assumeRole(any(AssumeRoleRequest.class))).thenReturn(
                AssumeRoleResponse.builder()
                        .credentials(Credentials.builder()
                                .accessKeyId("ASIA1234567890ABCDEF")
                                .secretAccessKey("secret-val")
                                .sessionToken("session-tok")
                                .build())
                        .assumedRoleUser(AssumedRoleUser.builder()
                                .arn("arn:aws:sts::123456789012:assumed-role/InfraXenExecutionRole/infraxen-exec-test")
                                .build())
                        .build());
        when(verifyStsClient.getCallerIdentity())
                .thenThrow(new RuntimeException("Verify failed secret=verySecret123"));

        AwsExecutionCredentialProvider.ExecutionCredentialException verifyEx = assertThrows(
                AwsExecutionCredentialProvider.ExecutionCredentialException.class,
                () -> provider.assumeExecutionCredentials(buildCommand(), connection));
        assertEquals("CALLER_IDENTITY_FAILED", verifyEx.getErrorCode());
        assertNull(verifyEx.getCause());
        assertFalse(verifyEx.getMessage().contains("verySecret123"));
    }

    private InfrastructureActionExecutionCommand buildCommand() {
        return new InfrastructureActionExecutionCommand(
                executionId,
                orgId,
                connectionId,
                UUID.randomUUID(),
                UUID.randomUUID(),
                InfrastructureActionType.START_EC2_INSTANCE,
                UUID.randomUUID(),
                "i-0123456789abcdef0",
                "EC2_INSTANCE",
                ACCOUNT_ID,
                "us-east-1",
                Map.of(),
                new InfrastructureActionApprovalPolicy.ServerSideExecutionContext(
                        true,
                        true,
                        UUID.randomUUID(),
                        OrganizationRole.ADMIN,
                        true,
                        null,
                        InfrastructureActionStatus.VALIDATED_DRY_RUN,
                        UUID.randomUUID(),
                        null,
                        true,
                        OffsetDateTime.now()));
    }
}
