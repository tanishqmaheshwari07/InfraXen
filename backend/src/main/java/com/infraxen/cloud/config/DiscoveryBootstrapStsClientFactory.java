package com.infraxen.cloud.config;

import org.springframework.stereotype.Component;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.AwsCredentials;
import software.amazon.awssdk.auth.credentials.AwsCredentialsProvider;
import software.amazon.awssdk.auth.credentials.AwsSessionCredentials;
import software.amazon.awssdk.auth.credentials.DefaultCredentialsProvider;
import software.amazon.awssdk.auth.credentials.ProfileCredentialsProvider;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.core.client.config.ClientOverrideConfiguration;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.sts.StsClient;

import java.time.Duration;
import java.util.Locale;
import java.util.Objects;

/**
 * Dedicated STS client factory for read-only cloud discovery and role verification.
 * <p>
 * Reads exclusively from {@link AwsDiscoveryProperties} and never inspects
 * action execution credentials or {@code INFRAXEN_ACTIONS_AWS_BOOTSTRAP_*} properties.
 */
@Component
public class DiscoveryBootstrapStsClientFactory {

    private final AwsDiscoveryProperties properties;

    public DiscoveryBootstrapStsClientFactory(AwsDiscoveryProperties properties) {
        this.properties = Objects.requireNonNull(properties, "AwsDiscoveryProperties is required");
    }

    public static final class DiscoveryCredentialException extends IllegalStateException {
        private final String errorCode;

        public DiscoveryCredentialException(String errorCode, String message) {
            super(message);
            this.errorCode = errorCode;
        }

        public DiscoveryCredentialException(String errorCode, String message, Throwable cause) {
            super(message, cause);
            this.errorCode = errorCode;
        }

        public String getErrorCode() {
            return errorCode;
        }
    }

    public StsClient createDiscoveryStsClient(Region targetRegion) {
        Region stsRegion = resolveStsRegion(targetRegion);

        Duration callTimeout = properties.getApiCallTimeout() != null
                ? properties.getApiCallTimeout()
                : Duration.ofSeconds(30);
        Duration attemptTimeout = properties.getApiAttemptTimeout() != null
                ? properties.getApiAttemptTimeout()
                : Duration.ofSeconds(10);

        ClientOverrideConfiguration timeoutConfig = ClientOverrideConfiguration.builder()
                .apiCallTimeout(callTimeout)
                .apiCallAttemptTimeout(attemptTimeout)
                .build();

        AwsCredentialsProvider credentialsProvider = buildCredentialsProvider();

        return StsClient.builder()
                .region(stsRegion)
                .credentialsProvider(credentialsProvider)
                .overrideConfiguration(timeoutConfig)
                .build();
    }

    Region resolveStsRegion(Region targetRegion) {
        String configuredRegion = trimToNull(properties.getStsRegion());
        if (configuredRegion != null) {
            return Region.of(configuredRegion);
        }
        return targetRegion != null ? targetRegion : Region.US_EAST_1;
    }

    AwsCredentialsProvider buildCredentialsProvider() {
        AwsDiscoveryProperties.CredentialMode mode = properties.getCredentialMode() != null
                ? properties.getCredentialMode()
                : AwsDiscoveryProperties.CredentialMode.EXPLICIT_KEYS;

        return switch (mode) {
            case EXPLICIT_KEYS -> buildExplicitKeysProvider();
            case PROFILE -> buildProfileProvider();
            case DEFAULT_CHAIN -> DefaultCredentialsProvider.create();
        };
    }

    private AwsCredentialsProvider buildExplicitKeysProvider() {
        String accessKeyId = trimToNull(properties.getAccessKeyId());
        String secretAccessKey = trimToNull(properties.getSecretAccessKey());
        if (accessKeyId == null || secretAccessKey == null) {
            throw new DiscoveryCredentialException(
                    "DISCOVERY_CREDENTIALS_MISSING",
                    "Explicit AWS discovery credentials are not configured"
            );
        }

        String sessionToken = trimToNull(properties.getSessionToken());
        if (accessKeyId.toUpperCase(Locale.ROOT).startsWith("ASIA") && sessionToken == null) {
            throw new DiscoveryCredentialException(
                    "DISCOVERY_SESSION_TOKEN_MISSING",
                    "Temporary AWS discovery access key requires an explicit session token"
            );
        }

        AwsCredentials credentials = sessionToken != null
                ? AwsSessionCredentials.create(accessKeyId, secretAccessKey, sessionToken)
                : AwsBasicCredentials.create(accessKeyId, secretAccessKey);
        return StaticCredentialsProvider.create(credentials);
    }

    private AwsCredentialsProvider buildProfileProvider() {
        String profileName = trimToNull(properties.getProfileName());
        if (profileName == null) {
            throw new DiscoveryCredentialException(
                    "DISCOVERY_PROFILE_MISSING",
                    "AWS discovery profile mode requires an explicit profileName"
            );
        }
        try {
            return ProfileCredentialsProvider.builder()
                    .profileName(profileName)
                    .build();
        } catch (RuntimeException ex) {
            throw new DiscoveryCredentialException(
                    "DISCOVERY_PROFILE_INVALID",
                    "Configured AWS discovery profile could not be initialized: " + ex.getClass().getSimpleName(),
                    ex
            );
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
