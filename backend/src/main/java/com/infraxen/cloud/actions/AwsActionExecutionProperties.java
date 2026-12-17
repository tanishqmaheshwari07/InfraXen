package com.infraxen.cloud.actions;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Configuration properties for dedicated AWS execution role assumption and
 * bounded EC2 execution/verification timeouts.
 * <p>
 * Execution remains disabled unless {@code infraxen.actions.execution.enabled=true}
 * and {@code START_EC2_INSTANCE} is explicitly allowlisted.
 */
@Component
@ConfigurationProperties(prefix = "infraxen.actions.execution.aws")
public class AwsActionExecutionProperties {

    /**
     * Explicit per-connection IAM role ARNs dedicated to controlled action execution.
     * Never falls back to {@code CloudConnection.roleArn} (the read-only discovery role).
     */
    private Map<UUID, String> connectionExecutionRoleArns = new HashMap<>();

    /**
     * Optional explicit default execution IAM role ARN when per-connection mapping is not set.
     * Must still be a dedicated execution role (never {@code InfraXenReadOnlyRole}).
     */
    private String defaultExecutionRoleArn;

    /**
     * STS AssumeRole session duration in seconds (900-3600). Defaults to 900 (15 minutes).
     */
    private int roleSessionDurationSeconds = 900;

    /**
     * Prefix for STS RoleSessionName.
     */
    private String roleSessionNamePrefix = "infraxen-exec";

    /**
     * Total API call timeout per AWS SDK request.
     */
    private Duration awsApiCallTimeout = Duration.ofSeconds(30);

    /**
     * Individual HTTP attempt timeout per AWS SDK request.
     */
    private Duration awsApiAttemptTimeout = Duration.ofSeconds(10);

    /**
     * Maximum wall-clock duration for post-mutation DescribeInstances state verification.
     */
    private Duration verificationTimeout = Duration.ofSeconds(60);

    /**
     * Delay between post-mutation DescribeInstances polling attempts.
     */
    private Duration verificationPollInterval = Duration.ofSeconds(3);

    /**
     * Hard upper bound on post-mutation DescribeInstances polling attempts.
     */
    private int maxVerificationAttempts = 20;

    public enum BootstrapCredentialMode {
        /**
         * Local/explicit mode: requires explicit bootstrapAccessKeyId + bootstrapSecretAccessKey
         * (and bootstrapSessionToken for temporary ASIA* keys). Fails closed when unset.
         */
        EXPLICIT_KEYS,
        /**
         * Explicit AWS workload-identity mode (e.g. EKS IRSA): exchanges an explicit OIDC
         * web-identity token file for a short-lived bootstrap session via anonymous STS before
         * assuming the target customer execution role. Never uses DefaultCredentialsProvider.
         */
        WEB_IDENTITY_TOKEN
    }

    /**
     * Bootstrap credential mode. Defaults to {@link BootstrapCredentialMode#EXPLICIT_KEYS}
     * so local development and unconfigured deployments fail closed without ambient lookup.
     */
    private BootstrapCredentialMode bootstrapCredentialMode = BootstrapCredentialMode.EXPLICIT_KEYS;

    /**
     * Explicit AWS bootstrap access key ID for assuming the dedicated execution role.
     * Never falls back to DefaultCredentialsProvider, local profiles, or ambient credentials.
     */
    private String bootstrapAccessKeyId;

    /**
     * Explicit AWS bootstrap secret access key for assuming the dedicated execution role.
     */
    private String bootstrapSecretAccessKey;

    /**
     * Optional explicit AWS bootstrap session token (required when bootstrapAccessKeyId uses temporary STS keys).
     */
    private String bootstrapSessionToken;

    /**
     * Optional explicit AWS STS region for bootstrap AssumeRole calls (defaults to target execution region).
     */
    private String bootstrapRegion;

    /**
     * Explicit IAM role ARN for WEB_IDENTITY_TOKEN workload-identity mode.
     */
    private String webIdentityRoleArn;

    /**
     * Explicit filesystem path to the projected OIDC JWT token file in WEB_IDENTITY_TOKEN mode.
     */
    private String webIdentityTokenFile;

    public Map<UUID, String> getConnectionExecutionRoleArns() {
        return connectionExecutionRoleArns;
    }

    public void setConnectionExecutionRoleArns(Map<UUID, String> connectionExecutionRoleArns) {
        this.connectionExecutionRoleArns = connectionExecutionRoleArns == null
                ? new HashMap<>()
                : new HashMap<>(connectionExecutionRoleArns);
    }

    public String getDefaultExecutionRoleArn() {
        return defaultExecutionRoleArn;
    }

    public void setDefaultExecutionRoleArn(String defaultExecutionRoleArn) {
        this.defaultExecutionRoleArn = defaultExecutionRoleArn;
    }

    public int getRoleSessionDurationSeconds() {
        return roleSessionDurationSeconds;
    }

    public void setRoleSessionDurationSeconds(int roleSessionDurationSeconds) {
        this.roleSessionDurationSeconds = roleSessionDurationSeconds;
    }

    public String getRoleSessionNamePrefix() {
        return roleSessionNamePrefix;
    }

    public void setRoleSessionNamePrefix(String roleSessionNamePrefix) {
        this.roleSessionNamePrefix = roleSessionNamePrefix;
    }

    public Duration getAwsApiCallTimeout() {
        return awsApiCallTimeout;
    }

    public void setAwsApiCallTimeout(Duration awsApiCallTimeout) {
        this.awsApiCallTimeout = awsApiCallTimeout;
    }

    public Duration getAwsApiAttemptTimeout() {
        return awsApiAttemptTimeout;
    }

    public void setAwsApiAttemptTimeout(Duration awsApiAttemptTimeout) {
        this.awsApiAttemptTimeout = awsApiAttemptTimeout;
    }

    public Duration getVerificationTimeout() {
        return verificationTimeout;
    }

    public void setVerificationTimeout(Duration verificationTimeout) {
        this.verificationTimeout = verificationTimeout;
    }

    public Duration getVerificationPollInterval() {
        return verificationPollInterval;
    }

    public void setVerificationPollInterval(Duration verificationPollInterval) {
        this.verificationPollInterval = verificationPollInterval;
    }

    public int getMaxVerificationAttempts() {
        return maxVerificationAttempts;
    }

    public void setMaxVerificationAttempts(int maxVerificationAttempts) {
        this.maxVerificationAttempts = maxVerificationAttempts;
    }

    public String getBootstrapAccessKeyId() {
        return bootstrapAccessKeyId;
    }

    public void setBootstrapAccessKeyId(String bootstrapAccessKeyId) {
        this.bootstrapAccessKeyId = bootstrapAccessKeyId;
    }

    public String getBootstrapSecretAccessKey() {
        return bootstrapSecretAccessKey;
    }

    public void setBootstrapSecretAccessKey(String bootstrapSecretAccessKey) {
        this.bootstrapSecretAccessKey = bootstrapSecretAccessKey;
    }

    public String getBootstrapSessionToken() {
        return bootstrapSessionToken;
    }

    public void setBootstrapSessionToken(String bootstrapSessionToken) {
        this.bootstrapSessionToken = bootstrapSessionToken;
    }

    public BootstrapCredentialMode getBootstrapCredentialMode() {
        return bootstrapCredentialMode;
    }

    public void setBootstrapCredentialMode(BootstrapCredentialMode bootstrapCredentialMode) {
        this.bootstrapCredentialMode = bootstrapCredentialMode != null
                ? bootstrapCredentialMode
                : BootstrapCredentialMode.EXPLICIT_KEYS;
    }

    public String getBootstrapRegion() {
        return bootstrapRegion;
    }

    public void setBootstrapRegion(String bootstrapRegion) {
        this.bootstrapRegion = bootstrapRegion;
    }

    public String getWebIdentityRoleArn() {
        return webIdentityRoleArn;
    }

    public void setWebIdentityRoleArn(String webIdentityRoleArn) {
        this.webIdentityRoleArn = webIdentityRoleArn;
    }

    public String getWebIdentityTokenFile() {
        return webIdentityTokenFile;
    }

    public void setWebIdentityTokenFile(String webIdentityTokenFile) {
        this.webIdentityTokenFile = webIdentityTokenFile;
    }
}
