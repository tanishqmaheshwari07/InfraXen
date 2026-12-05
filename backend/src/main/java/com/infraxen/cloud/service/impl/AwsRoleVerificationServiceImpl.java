
package com.infraxen.cloud.service.impl;

import com.infraxen.cloud.entity.CloudConnection;
import com.infraxen.cloud.service.AwsRoleVerificationService;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import software.amazon.awssdk.auth.credentials.AwsSessionCredentials;
import software.amazon.awssdk.auth.credentials.DefaultCredentialsProvider;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.awscore.exception.AwsServiceException;
import software.amazon.awssdk.core.exception.SdkException;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.sts.StsClient;
import software.amazon.awssdk.services.sts.model.AssumeRoleRequest;
import software.amazon.awssdk.services.sts.model.AssumeRoleResponse;
import software.amazon.awssdk.services.sts.model.GetCallerIdentityResponse;

@Service
public class AwsRoleVerificationServiceImpl
        implements AwsRoleVerificationService {

    private static final Logger logger =
            LoggerFactory.getLogger(AwsRoleVerificationServiceImpl.class);

    @Override
    public String verifyRoleAndGetAccountId(CloudConnection connection) {

        Region region = Region.of(connection.getRegion());

        try (StsClient stsClient = StsClient.builder()
                .region(region)
                .credentialsProvider(DefaultCredentialsProvider.create())
                .build()) {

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

            try (StsClient assumedRoleStsClient = StsClient.builder()
                    .region(region)
                    .credentialsProvider(
                            StaticCredentialsProvider.create(temporaryCredentials)
                    )
                    .build()) {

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
