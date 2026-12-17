package com.infraxen.cloud.actions;

import com.infraxen.cloud.entity.CloudConnection;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.auth.credentials.AwsSessionCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.core.client.config.ClientOverrideConfiguration;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.sts.StsClient;
import software.amazon.awssdk.services.sts.model.AssumeRoleRequest;
import software.amazon.awssdk.services.sts.model.AssumeRoleResponse;
import software.amazon.awssdk.services.sts.model.Credentials;
import software.amazon.awssdk.services.sts.model.GetCallerIdentityResponse;

import java.time.Duration;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;
import java.util.function.BiFunction;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Assumes short-lived STS credentials for a dedicated AWS execution IAM role.
 * <p>
 * Security invariants:
 * <ul>
 *   <li>Never reuses or falls back to {@code CloudConnection.roleArn} / {@code InfraXenReadOnlyRole}.</li>
 *   <li>Never falls back to local developer AWS profiles or ambient EC2 credentials.</li>
 *   <li>Requires {@code externalId} and validates the target 12-digit AWS account via {@code GetCallerIdentity}.</li>
 *   <li>Never logs temporary access key IDs, secret keys, or session tokens.</li>
 * </ul>
 */
@Component
public class AwsExecutionCredentialProvider {

    private static final Logger log = LoggerFactory.getLogger(AwsExecutionCredentialProvider.class);
    private static final Pattern AWS_ACCOUNT_ID_PATTERN = Pattern.compile("^\\d{12}$");
    private static final Pattern IAM_ROLE_ARN_PATTERN =
            Pattern.compile("^arn:aws:iam::(\\d{12}):role/([\\w+=,.@/-]{1,512})$");
    private static final int MIN_SESSION_SECONDS = 900;
    private static final int MAX_SESSION_SECONDS = 3600;

    private final ExecutionBootstrapStsClientFactory bootstrapStsClientFactory;
    private final AwsActionExecutionProperties properties;
    private final BiFunction<AwsSessionCredentials, Region, StsClient> verificationStsClientFactory;

    @Autowired
    public AwsExecutionCredentialProvider(
            ExecutionBootstrapStsClientFactory bootstrapStsClientFactory,
            AwsActionExecutionProperties properties) {
        this(bootstrapStsClientFactory, properties, defaultVerificationStsClientFactory(properties));
    }

    AwsExecutionCredentialProvider(
            ExecutionBootstrapStsClientFactory bootstrapStsClientFactory,
            AwsActionExecutionProperties properties,
            BiFunction<AwsSessionCredentials, Region, StsClient> verificationStsClientFactory) {
        this.bootstrapStsClientFactory = Objects.requireNonNull(
                bootstrapStsClientFactory,
                "bootstrapStsClientFactory is required");
        this.properties = Objects.requireNonNull(properties, "properties is required");
        this.verificationStsClientFactory = Objects.requireNonNull(
                verificationStsClientFactory,
                "verificationStsClientFactory is required");
    }

    public record ExecutionCredentials(
            AwsSessionCredentials sessionCredentials,
            String executionRoleArn,
            String assumedRoleArn,
            String verifiedAccountId
    ) {
    }

    public static final class ExecutionCredentialException extends RuntimeException {
        private final String errorCode;

        public ExecutionCredentialException(String errorCode, String message) {
            super(message);
            this.errorCode = errorCode;
        }

        public ExecutionCredentialException(String errorCode, String message, Throwable cause) {
            super(message, cause);
            this.errorCode = errorCode;
        }

        public String getErrorCode() {
            return errorCode;
        }
    }

    public ExecutionCredentials assumeExecutionCredentials(
            InfrastructureActionExecutionCommand command,
            CloudConnection connection) {
        Objects.requireNonNull(command, "command is required");
        Objects.requireNonNull(connection, "connection is required");

        String expectedAccountId = normalizeAndValidateAccountId(command.awsAccountId());
        String connectionAccountId = normalizeAndValidateAccountId(connection.getAccountId());
        if (!expectedAccountId.equals(connectionAccountId)) {
            throw new ExecutionCredentialException(
                    "ACCOUNT_MISMATCH",
                    "CloudConnection account does not match execution command account");
        }

        String region = requireNonBlank(command.awsRegion(), "EXECUTION_REGION_MISSING", "Execution AWS region is required");
        String externalId = requireNonBlank(
                connection.getExternalId(),
                "EXECUTION_EXTERNAL_ID_MISSING",
                "CloudConnection externalId is required for execution role assumption");

        String executionRoleArn = resolveAndValidateExecutionRoleArn(connection, expectedAccountId);
        int durationSeconds = Math.clamp(
                properties.getRoleSessionDurationSeconds(),
                MIN_SESSION_SECONDS,
                MAX_SESSION_SECONDS);
        String sessionName = buildRoleSessionName(command.executionId());

        AssumeRoleResponse assumeRoleResponse;
        try (StsClient bootstrapStsClient = bootstrapStsClientFactory.createBootstrapStsClient(
                properties,
                Region.of(region))) {
            AssumeRoleRequest request = AssumeRoleRequest.builder()
                    .roleArn(executionRoleArn)
                    .roleSessionName(sessionName)
                    .externalId(externalId)
                    .durationSeconds(durationSeconds)
                    .build();
            assumeRoleResponse = bootstrapStsClient.assumeRole(request);
        } catch (ExecutionCredentialException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new ExecutionCredentialException(
                    "STS_ASSUME_ROLE_FAILED",
                    "Failed to assume dedicated AWS execution role: " + sanitizeExceptionMessage(ex),
                    ex);
        }

        if (assumeRoleResponse == null || assumeRoleResponse.credentials() == null) {
            throw new ExecutionCredentialException(
                    "STS_EMPTY_CREDENTIALS",
                    "STS AssumeRole returned empty credentials");
        }

        Credentials creds = assumeRoleResponse.credentials();
        String sessionAccessKeyId = trimToNull(creds.accessKeyId());
        String sessionSecretKey = trimToNull(creds.secretAccessKey());
        String sessionToken = trimToNull(creds.sessionToken());
        if (sessionAccessKeyId == null || sessionSecretKey == null || sessionToken == null) {
            throw new ExecutionCredentialException(
                    "STS_INCOMPLETE_CREDENTIALS",
                    "STS AssumeRole returned incomplete temporary credentials");
        }
        AwsSessionCredentials sessionCredentials = AwsSessionCredentials.create(
                sessionAccessKeyId,
                sessionSecretKey,
                sessionToken);

        String assumedRoleArn = assumeRoleResponse.assumedRoleUser() != null
                ? trimToNull(assumeRoleResponse.assumedRoleUser().arn())
                : null;
        validateAssumedRoleUserArn(assumedRoleArn, expectedAccountId, executionRoleArn);

        verifyCallerIdentity(sessionCredentials, Region.of(region), expectedAccountId);

        log.debug(
                "Assumed dedicated execution role for executionId={} connectionId={} accountId={} region={}",
                command.executionId(),
                connection.getId(),
                expectedAccountId,
                region);

        return new ExecutionCredentials(sessionCredentials, executionRoleArn, assumedRoleArn, expectedAccountId);
    }

    private String resolveAndValidateExecutionRoleArn(CloudConnection connection, String expectedAccountId) {
        String mapped = properties.getConnectionExecutionRoleArns().get(connection.getId());
        String candidate = (mapped != null && !mapped.isBlank())
                ? mapped.trim()
                : (properties.getDefaultExecutionRoleArn() != null
                        ? properties.getDefaultExecutionRoleArn().trim()
                        : null);

        if (candidate == null || candidate.isBlank()) {
            throw new ExecutionCredentialException(
                    "EXECUTION_ROLE_NOT_CONFIGURED",
                    "No dedicated AWS execution role ARN is configured for cloud connection " + connection.getId());
        }

        if (connection.getRoleArn() != null && candidate.equalsIgnoreCase(connection.getRoleArn().trim())) {
            throw new ExecutionCredentialException(
                    "READ_ONLY_ROLE_REJECTED",
                    "Dedicated execution role must not reuse CloudConnection read-only roleArn");
        }

        if (isReadOnlyRoleName(candidate)) {
            throw new ExecutionCredentialException(
                    "READ_ONLY_ROLE_REJECTED",
                    "Execution role ARN must not reference a read-only role");
        }

        Matcher matcher = IAM_ROLE_ARN_PATTERN.matcher(candidate);
        if (!matcher.matches()) {
            throw new ExecutionCredentialException(
                    "INVALID_EXECUTION_ROLE_ARN",
                    "Configured execution role ARN is not a valid AWS IAM role ARN");
        }

        String roleAccountId = matcher.group(1);
        if (!expectedAccountId.equals(roleAccountId)) {
            throw new ExecutionCredentialException(
                    "EXECUTION_ROLE_ACCOUNT_MISMATCH",
                    "Execution role ARN account does not match target AWS account");
        }

        return candidate;
    }

    private void verifyCallerIdentity(
            AwsSessionCredentials sessionCredentials,
            Region region,
            String expectedAccountId) {
        try (StsClient verifyClient = verificationStsClientFactory.apply(sessionCredentials, region)) {
            GetCallerIdentityResponse identity = verifyClient.getCallerIdentity();
            String actualAccount = identity != null ? identity.account() : null;
            if (!expectedAccountId.equals(actualAccount)) {
                throw new ExecutionCredentialException(
                        "CALLER_IDENTITY_ACCOUNT_MISMATCH",
                        "Assumed execution credentials resolved to unexpected AWS account");
            }
        } catch (ExecutionCredentialException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new ExecutionCredentialException(
                    "CALLER_IDENTITY_FAILED",
                    "Failed to verify assumed execution role caller identity: " + sanitizeExceptionMessage(ex),
                    ex);
        }
    }

    private String normalizeAndValidateAccountId(String accountId) {
        if (accountId == null || !AWS_ACCOUNT_ID_PATTERN.matcher(accountId.trim()).matches()) {
            throw new ExecutionCredentialException(
                    "INVALID_AWS_ACCOUNT_ID",
                    "A valid 12-digit AWS account ID is required");
        }
        return accountId.trim();
    }

    private String requireNonBlank(String value, String errorCode, String message) {
        if (value == null || value.isBlank()) {
            throw new ExecutionCredentialException(errorCode, message);
        }
        return value.trim();
    }

    private String buildRoleSessionName(UUID executionId) {
        String prefix = properties.getRoleSessionNamePrefix();
        String sanitizedPrefix = (prefix == null || prefix.isBlank())
                ? "infraxen-exec"
                : prefix.replaceAll("[^a-zA-Z0-9+=,.@_-]", "-");
        String suffix = executionId != null
                ? executionId.toString().replace("-", "").substring(0, 12)
                : "session";
        String full = sanitizedPrefix + "-" + suffix;
        return full.length() > 64 ? full.substring(0, 64) : full;
    }

    private String sanitizeExceptionMessage(Throwable ex) {
        String safe = SensitiveDataSanitizer.sanitizeText(ex != null ? ex.getMessage() : null, 240);
        if (safe == null) {
            return ex != null ? ex.getClass().getSimpleName() : "ExecutionCredentialError";
        }
        return safe;
    }

    private boolean isReadOnlyRoleName(String roleArn) {
        String normalized = roleArn.toLowerCase(Locale.ROOT).replace("-", "").replace("_", "");
        return normalized.contains("readonly");
    }

    private void validateAssumedRoleUserArn(
            String assumedRoleArn,
            String expectedAccountId,
            String executionRoleArn) {
        if (assumedRoleArn == null) {
            throw new ExecutionCredentialException(
                    "ASSUMED_ROLE_ARN_MISSING",
                    "STS AssumeRole response did not include AssumedRoleUser ARN");
        }
        Matcher assumedMatcher = Pattern
                .compile("^arn:aws:sts::(\\d{12}):assumed-role/([\\w+=,.@-]{1,64})/([\\w+=,.@-]{2,64})$")
                .matcher(assumedRoleArn);
        if (!assumedMatcher.matches()) {
            throw new ExecutionCredentialException(
                    "INVALID_ASSUMED_ROLE_ARN",
                    "STS AssumedRoleUser ARN is malformed");
        }
        if (!expectedAccountId.equals(assumedMatcher.group(1))) {
            throw new ExecutionCredentialException(
                    "ASSUMED_ROLE_ACCOUNT_MISMATCH",
                    "STS AssumedRoleUser ARN account does not match target AWS account");
        }
        int lastSlash = executionRoleArn.lastIndexOf('/');
        String expectedRoleName = lastSlash >= 0 ? executionRoleArn.substring(lastSlash + 1) : executionRoleArn;
        if (!expectedRoleName.equals(assumedMatcher.group(2))) {
            throw new ExecutionCredentialException(
                    "ASSUMED_ROLE_NAME_MISMATCH",
                    "STS AssumedRoleUser ARN role name does not match requested execution role");
        }
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static BiFunction<AwsSessionCredentials, Region, StsClient> defaultVerificationStsClientFactory(
            AwsActionExecutionProperties properties) {
        return (credentials, region) -> {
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
            return StsClient.builder()
                    .region(region)
                    .credentialsProvider(StaticCredentialsProvider.create(credentials))
                    .overrideConfiguration(overrideConfig)
                    .build();
        };
    }
}
