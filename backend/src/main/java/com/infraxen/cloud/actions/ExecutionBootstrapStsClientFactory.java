package com.infraxen.cloud.actions;

import org.springframework.stereotype.Component;
import software.amazon.awssdk.auth.credentials.AnonymousCredentialsProvider;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.AwsCredentials;
import software.amazon.awssdk.auth.credentials.AwsCredentialsProvider;
import software.amazon.awssdk.auth.credentials.AwsSessionCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.core.client.config.ClientOverrideConfiguration;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.sts.StsClient;
import software.amazon.awssdk.services.sts.auth.StsAssumeRoleWithWebIdentityCredentialsProvider;
import software.amazon.awssdk.services.sts.model.AssumeRoleWithWebIdentityRequest;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Locale;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Explicit bootstrap {@link StsClient} factory for controlled AWS action execution.
 * <p>
 * Security invariant: never uses {@code DefaultCredentialsProvider}, local AWS profiles,
 * or ambient EC2/IMDS credentials. Supports explicit bootstrap keys (default, failing closed
 * when missing) and opt-in OIDC web-identity token files for hosted workload identity.
 */
@Component
public class ExecutionBootstrapStsClientFactory {

    private static final Pattern IAM_ROLE_ARN_PATTERN =
            Pattern.compile("^arn:aws:iam::(\\d{12}):role/([\\w+=,.@/-]{1,512})$");

    public StsClient createBootstrapStsClient(
            AwsActionExecutionProperties properties,
            Region targetRegion) {
        if (properties == null) {
            throw new AwsExecutionCredentialProvider.ExecutionCredentialException(
                    "BOOTSTRAP_CREDENTIALS_MISSING",
                    "AWS execution configuration properties are missing");
        }

        String configuredRegion = trimToNull(properties.getBootstrapRegion());
        Region stsRegion = configuredRegion != null
                ? Region.of(configuredRegion)
                : (targetRegion != null ? targetRegion : Region.US_EAST_1);

        Duration callTimeout = properties.getAwsApiCallTimeout() != null
                ? properties.getAwsApiCallTimeout()
                : Duration.ofSeconds(30);
        Duration attemptTimeout = properties.getAwsApiAttemptTimeout() != null
                ? properties.getAwsApiAttemptTimeout()
                : Duration.ofSeconds(10);

        ClientOverrideConfiguration overrideConfig = ClientOverrideConfiguration.builder()
                .apiCallTimeout(callTimeout)
                .apiCallAttemptTimeout(attemptTimeout)
                .build();

        AwsActionExecutionProperties.BootstrapCredentialMode mode = properties.getBootstrapCredentialMode() != null
                ? properties.getBootstrapCredentialMode()
                : AwsActionExecutionProperties.BootstrapCredentialMode.EXPLICIT_KEYS;

        AwsCredentialsProvider credentialsProvider = switch (mode) {
            case EXPLICIT_KEYS -> buildExplicitKeysProvider(properties);
            case WEB_IDENTITY_TOKEN -> buildWebIdentityProvider(properties, stsRegion, overrideConfig);
        };

        return StsClient.builder()
                .region(stsRegion)
                .credentialsProvider(credentialsProvider)
                .overrideConfiguration(overrideConfig)
                .build();
    }

    private AwsCredentialsProvider buildExplicitKeysProvider(AwsActionExecutionProperties properties) {
        String accessKeyId = trimToNull(properties.getBootstrapAccessKeyId());
        String secretAccessKey = trimToNull(properties.getBootstrapSecretAccessKey());
        if (accessKeyId == null || secretAccessKey == null) {
            throw new AwsExecutionCredentialProvider.ExecutionCredentialException(
                    "BOOTSTRAP_CREDENTIALS_MISSING",
                    "Explicit AWS execution bootstrap credentials are not configured");
        }

        String sessionToken = trimToNull(properties.getBootstrapSessionToken());
        if (accessKeyId.toUpperCase(Locale.ROOT).startsWith("ASIA") && sessionToken == null) {
            throw new AwsExecutionCredentialProvider.ExecutionCredentialException(
                    "BOOTSTRAP_SESSION_TOKEN_MISSING",
                    "Temporary bootstrap access key requires an explicit bootstrap session token");
        }

        AwsCredentials credentials = sessionToken != null
                ? AwsSessionCredentials.create(accessKeyId, secretAccessKey, sessionToken)
                : AwsBasicCredentials.create(accessKeyId, secretAccessKey);
        return StaticCredentialsProvider.create(credentials);
    }

    private AwsCredentialsProvider buildWebIdentityProvider(
            AwsActionExecutionProperties properties,
            Region stsRegion,
            ClientOverrideConfiguration overrideConfig) {
        String webIdentityRoleArn = trimToNull(properties.getWebIdentityRoleArn());
        String tokenFileRaw = trimToNull(properties.getWebIdentityTokenFile());
        if (webIdentityRoleArn == null || tokenFileRaw == null) {
            throw new AwsExecutionCredentialProvider.ExecutionCredentialException(
                    "WEB_IDENTITY_CONFIG_MISSING",
                    "Web-identity workload authentication requires explicit role ARN and token file path");
        }
        if (!IAM_ROLE_ARN_PATTERN.matcher(webIdentityRoleArn).matches()) {
            throw new AwsExecutionCredentialProvider.ExecutionCredentialException(
                    "INVALID_WEB_IDENTITY_ROLE_ARN",
                    "Configured web-identity role ARN is not a valid AWS IAM role ARN");
        }
        if (webIdentityRoleArn.toLowerCase(Locale.ROOT).replace("-", "").replace("_", "").contains("readonly")) {
            throw new AwsExecutionCredentialProvider.ExecutionCredentialException(
                    "READ_ONLY_ROLE_REJECTED",
                    "Web-identity bootstrap role must not reference a read-only role");
        }

        Path tokenPath = Path.of(tokenFileRaw);
        if (!Files.isRegularFile(tokenPath) || !Files.isReadable(tokenPath)) {
            throw new AwsExecutionCredentialProvider.ExecutionCredentialException(
                    "WEB_IDENTITY_TOKEN_FILE_INVALID",
                    "Configured web-identity token file does not exist or is unreadable");
        }

        StsClient anonymousStsClient = StsClient.builder()
                .region(stsRegion)
                .credentialsProvider(AnonymousCredentialsProvider.create())
                .overrideConfiguration(overrideConfig)
                .build();

        String sessionPrefix = trimToNull(properties.getRoleSessionNamePrefix());
        String basePrefix = sessionPrefix != null
                ? sessionPrefix.replaceAll("[^a-zA-Z0-9+=,.@_-]", "-")
                : "infraxen-wi";

        return StsAssumeRoleWithWebIdentityCredentialsProvider.builder()
                .stsClient(anonymousStsClient)
                .refreshRequest(() -> {
                    String webIdentityToken = readWebIdentityToken(tokenPath);
                    String sessionName = (basePrefix + "-" + UUID.randomUUID().toString().replace("-", "").substring(0, 12));
                    if (sessionName.length() > 64) {
                        sessionName = sessionName.substring(0, 64);
                    }
                    return AssumeRoleWithWebIdentityRequest.builder()
                            .roleArn(webIdentityRoleArn)
                            .roleSessionName(sessionName)
                            .webIdentityToken(webIdentityToken)
                            .build();
                })
                .build();
    }

    private String readWebIdentityToken(Path tokenPath) {
        try {
            String token = Files.readString(tokenPath, StandardCharsets.UTF_8).trim();
            if (token.isEmpty()) {
                throw new AwsExecutionCredentialProvider.ExecutionCredentialException(
                        "WEB_IDENTITY_TOKEN_EMPTY",
                        "Web-identity token file is empty");
            }
            return token;
        } catch (IOException ex) {
            throw new AwsExecutionCredentialProvider.ExecutionCredentialException(
                    "WEB_IDENTITY_TOKEN_READ_FAILED",
                    "Failed to read web-identity token file: " + ex.getClass().getSimpleName(),
                    ex);
        }
    }

    private String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
