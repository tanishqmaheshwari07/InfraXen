package com.infraxen.cloud.service.impl;

import com.infraxen.cloud.config.DiscoveryBootstrapStsClientFactory;
import com.infraxen.cloud.config.DiscoveryBootstrapStsClientFactory.DiscoveryCredentialException;
import com.infraxen.cloud.entity.CloudConnection;
import com.infraxen.cloud.service.AwsRoleVerificationService;
import lombok.RequiredArgsConstructor;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import software.amazon.awssdk.auth.credentials.AwsSessionCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.awscore.exception.AwsServiceException;
import software.amazon.awssdk.core.client.config.ClientOverrideConfiguration;
import software.amazon.awssdk.core.exception.SdkException;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.sts.StsClient;
import software.amazon.awssdk.services.sts.model.AssumeRoleRequest;
import software.amazon.awssdk.services.sts.model.AssumeRoleResponse;
import software.amazon.awssdk.services.sts.model.GetCallerIdentityResponse;

import java.time.Duration;

@Service
@RequiredArgsConstructor
public class AwsRoleVerificationServiceImpl
        implements AwsRoleVerificationService {

    private static final Logger logger =
            LoggerFactory.getLogger(AwsRoleVerificationServiceImpl.class);

    private final DiscoveryBootstrapStsClientFactory discoveryStsClientFactory;

    @Override
    public String verifyRoleAndGetAccountId(CloudConnection connection) {

        Region region = Region.of(connection.getRegion());
        ClientOverrideConfiguration timeoutConfig = ClientOverrideConfiguration.builder()
                .apiCallTimeout(Duration.ofSeconds(30))
                .apiCallAttemptTimeout(Duration.ofSeconds(10))
                .build();

        try (StsClient stsClient = discoveryStsClientFactory.createDiscoveryStsClient(region)) {

            AssumeRoleRequest assumeRoleRequest = AssumeRoleRequest.builder()
                    .roleArn(connection.getRoleArn())
                    .roleSessionName("InfraXen-Connection-Verification")
                    .externalId(connection.getExternalId())
                    .durationSeconds(900)
                    .build();

            AssumeRoleResponse assumeRoleResponse =
                    stsClient.assumeRole(assumeRoleRequest);

            var credentials = assumeRoleResponse.credentials();

            AwsSessionCredentials temporaryCredentials =
                    AwsSessionCredentials.create(
                            credentials.accessKeyId(),
                            credentials.secretAccessKey(),
                            credentials.sessionToken()
                    );

            var assumedBuilder = StsClient.builder()
                    .region(region)
                    .credentialsProvider(
                            StaticCredentialsProvider.create(temporaryCredentials)
                    );
            assumedBuilder.overrideConfiguration(timeoutConfig);

            try (StsClient assumedRoleStsClient = assumedBuilder.build()) {

                GetCallerIdentityResponse identityResponse =
                        assumedRoleStsClient.getCallerIdentity();

                String accountId = identityResponse.account();

                if (accountId == null || !accountId.matches("\\d{12}")) {
                    throw new IllegalStateException(
                            "AWS returned an invalid account ID"
                    );
                }

                return accountId;
            }

        } catch (DiscoveryCredentialException exception) {
            logger.error(
                    "AWS discovery credential error for cloud connection {}. Error code: {}",
                    connection.getId(),
                    exception.getErrorCode()
            );
            throw new IllegalStateException(
                    "AWS role verification failed",
                    exception
            );
        } catch (SdkException exception) {

            String errorCode = (exception instanceof AwsServiceException awsEx && awsEx.awsErrorDetails() != null)
                    ? awsEx.awsErrorDetails().errorCode()
                    : exception.getClass().getSimpleName();

            logger.error(
                    "AWS STS verification failed for cloud connection {}. AWS error code: {}",
                    connection.getId(),
                    errorCode
            );

            throw new IllegalStateException(
                    "AWS role verification failed",
                    exception
            );
        }
    }
}