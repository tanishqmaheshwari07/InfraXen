package com.infraxen.cloud.config;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Configuration;

import java.time.Duration;

/**
 * Isolated AWS bootstrap credential configuration for read-only cloud discovery and
 * connection role verification.
 * <p>
 * Strictly separated from {@code infraxen.actions.execution.aws} so action execution
 * bootstrap credentials are never implicitly reused by discovery.
 */
@Configuration
@ConfigurationProperties(prefix = "infraxen.cloud.discovery.aws")
@Getter
@Setter
public class AwsDiscoveryProperties {

    public enum CredentialMode {
        /**
         * Explicit static or temporary keys configured under {@code infraxen.cloud.discovery.aws.*}.
         * Fails closed when required keys or temporary session tokens are missing.
         */
        EXPLICIT_KEYS,
        /**
         * Explicit AWS CLI/SDK named profile via {@code ProfileCredentialsProvider}.
         */
        PROFILE,
        /**
         * Explicit opt-in to AWS SDK {@code DefaultCredentialsProvider}.
         * Never used implicitly as a fallback.
         */
        DEFAULT_CHAIN
    }

    private CredentialMode credentialMode = CredentialMode.EXPLICIT_KEYS;
    private String accessKeyId;
    private String secretAccessKey;
    private String sessionToken;
    private String profileName;
    private String stsRegion;
    private Duration apiCallTimeout = Duration.ofSeconds(30);
    private Duration apiAttemptTimeout = Duration.ofSeconds(10);

    public void setCredentialMode(CredentialMode credentialMode) {
        this.credentialMode = credentialMode != null ? credentialMode : CredentialMode.EXPLICIT_KEYS;
    }

    @Override
    public String toString() {
        return "AwsDiscoveryProperties{credentialMode=" + credentialMode
                + ", profileName='" + (profileName != null && !profileName.isBlank() ? "[CONFIGURED]" : "")
                + "', stsRegion='" + (stsRegion != null ? stsRegion : "") + "'}";
    }
}
