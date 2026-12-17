package com.infraxen.cloud.config;

import com.infraxen.cloud.actions.AwsActionExecutionProperties;
import org.junit.jupiter.api.Test;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.AwsCredentials;
import software.amazon.awssdk.auth.credentials.AwsCredentialsProvider;
import software.amazon.awssdk.auth.credentials.AwsSessionCredentials;
import software.amazon.awssdk.auth.credentials.DefaultCredentialsProvider;
import software.amazon.awssdk.auth.credentials.ProfileCredentialsProvider;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.sts.StsClient;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

class DiscoveryBootstrapStsClientFactoryTest {

    @Test
    void explicitKeys_staticAccessKey_createsStaticBasicCredentialsAndStsClient() {
        AwsDiscoveryProperties props = new AwsDiscoveryProperties();
        props.setCredentialMode(AwsDiscoveryProperties.CredentialMode.EXPLICIT_KEYS);
        props.setAccessKeyId("AKIAEXAMPLESTATIC123");
        props.setSecretAccessKey("example-secret-key-value");
        props.setStsRegion("ap-south-1");

        DiscoveryBootstrapStsClientFactory factory = new DiscoveryBootstrapStsClientFactory(props);
        AwsCredentialsProvider provider = factory.buildCredentialsProvider();

        assertInstanceOf(StaticCredentialsProvider.class, provider);
        AwsCredentials resolved = provider.resolveCredentials();
        assertInstanceOf(AwsBasicCredentials.class, resolved);
        assertEquals("AKIAEXAMPLESTATIC123", resolved.accessKeyId());
        assertEquals(Region.AP_SOUTH_1, factory.resolveStsRegion(Region.US_EAST_1));

        try (StsClient client = factory.createDiscoveryStsClient(Region.US_EAST_1)) {
            assertNotNull(client);
        }
    }

    @Test
    void explicitKeys_temporaryAsiaKeyWithSessionToken_createsSessionCredentials() {
        AwsDiscoveryProperties props = new AwsDiscoveryProperties();
        props.setCredentialMode(AwsDiscoveryProperties.CredentialMode.EXPLICIT_KEYS);
        props.setAccessKeyId("ASIAEXAMPLETEMP12345");
        props.setSecretAccessKey("example-secret-key-value");
        props.setSessionToken("example-session-token-value");

        DiscoveryBootstrapStsClientFactory factory = new DiscoveryBootstrapStsClientFactory(props);
        AwsCredentialsProvider provider = factory.buildCredentialsProvider();

        assertInstanceOf(StaticCredentialsProvider.class, provider);
        AwsCredentials resolved = provider.resolveCredentials();
        AwsSessionCredentials session = assertInstanceOf(AwsSessionCredentials.class, resolved);
        assertEquals("ASIAEXAMPLETEMP12345", session.accessKeyId());
        assertEquals("example-session-token-value", session.sessionToken());
    }

    @Test
    void explicitKeys_temporaryAsiaKeyWithoutSessionToken_failsClosed() {
        AwsDiscoveryProperties props = new AwsDiscoveryProperties();
        props.setCredentialMode(AwsDiscoveryProperties.CredentialMode.EXPLICIT_KEYS);
        props.setAccessKeyId("ASIAEXAMPLETEMP12345");
        props.setSecretAccessKey("example-secret-key-value");

        DiscoveryBootstrapStsClientFactory factory = new DiscoveryBootstrapStsClientFactory(props);

        var ex = assertThrows(
                DiscoveryBootstrapStsClientFactory.DiscoveryCredentialException.class,
                factory::buildCredentialsProvider
        );
        assertEquals("DISCOVERY_SESSION_TOKEN_MISSING", ex.getErrorCode());
    }

    @Test
    void explicitKeys_missingCredentials_failsClosedWithoutFallingBackToExecutionProperties() {
        // Execution properties populated separately must never satisfy discovery credentials
        AwsActionExecutionProperties execProps = new AwsActionExecutionProperties();
        execProps.setBootstrapAccessKeyId("ASIAEXECUTIONONLY123");
        execProps.setBootstrapSecretAccessKey("exec-secret");
        execProps.setBootstrapSessionToken("exec-token");
        assertNotNull(execProps.getBootstrapAccessKeyId());

        AwsDiscoveryProperties discoveryProps = new AwsDiscoveryProperties();
        DiscoveryBootstrapStsClientFactory factory = new DiscoveryBootstrapStsClientFactory(discoveryProps);

        var ex = assertThrows(
                DiscoveryBootstrapStsClientFactory.DiscoveryCredentialException.class,
                factory::buildCredentialsProvider
        );
        assertEquals("DISCOVERY_CREDENTIALS_MISSING", ex.getErrorCode());
    }

    @Test
    void profileMode_usesExplicitProfileAndRejectsMissingProfileName() {
        AwsDiscoveryProperties missingProfile = new AwsDiscoveryProperties();
        missingProfile.setCredentialMode(AwsDiscoveryProperties.CredentialMode.PROFILE);

        DiscoveryBootstrapStsClientFactory missingFactory = new DiscoveryBootstrapStsClientFactory(missingProfile);
        var ex = assertThrows(
                DiscoveryBootstrapStsClientFactory.DiscoveryCredentialException.class,
                missingFactory::buildCredentialsProvider
        );
        assertEquals("DISCOVERY_PROFILE_MISSING", ex.getErrorCode());

        AwsDiscoveryProperties validProfile = new AwsDiscoveryProperties();
        validProfile.setCredentialMode(AwsDiscoveryProperties.CredentialMode.PROFILE);
        validProfile.setProfileName("infraxen-discovery");

        DiscoveryBootstrapStsClientFactory validFactory = new DiscoveryBootstrapStsClientFactory(validProfile);
        AwsCredentialsProvider provider = validFactory.buildCredentialsProvider();
        assertInstanceOf(ProfileCredentialsProvider.class, provider);
    }

    @Test
    void defaultChainMode_onlyUsedWhenExplicitlySelected() {
        AwsDiscoveryProperties props = new AwsDiscoveryProperties();
        props.setCredentialMode(AwsDiscoveryProperties.CredentialMode.DEFAULT_CHAIN);

        DiscoveryBootstrapStsClientFactory factory = new DiscoveryBootstrapStsClientFactory(props);
        AwsCredentialsProvider provider = factory.buildCredentialsProvider();
        assertInstanceOf(DefaultCredentialsProvider.class, provider);
        assertEquals(Region.AP_SOUTH_1, factory.resolveStsRegion(Region.AP_SOUTH_1));
        assertEquals(Region.US_EAST_1, factory.resolveStsRegion(null));
    }

    @Test
    void discoveryPropertiesToString_doesNotLeakSecrets() {
        AwsDiscoveryProperties props = new AwsDiscoveryProperties();
        props.setAccessKeyId("AKIATESTKEY");
        props.setSecretAccessKey("SUPER_SECRET_DISCOVERY_KEY");
        props.setSessionToken("SUPER_SECRET_SESSION_TOKEN");
        props.setProfileName("infraxen-discovery");

        String text = props.toString();
        assertFalse(text.contains("AKIATESTKEY"));
        assertFalse(text.contains("SUPER_SECRET_DISCOVERY_KEY"));
        assertFalse(text.contains("SUPER_SECRET_SESSION_TOKEN"));
        assertFalse(text.contains("infraxen-discovery"));
    }
}
