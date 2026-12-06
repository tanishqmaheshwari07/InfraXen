package com.infraxen.cloud.service.impl;

import com.infraxen.cloud.entity.CloudConnection;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;
import software.amazon.awssdk.awscore.exception.AwsErrorDetails;
import software.amazon.awssdk.core.exception.SdkClientException;
import software.amazon.awssdk.services.sts.StsClient;
import software.amazon.awssdk.services.sts.StsClientBuilder;
import software.amazon.awssdk.services.sts.model.AssumeRoleRequest;
import software.amazon.awssdk.services.sts.model.AssumeRoleResponse;
import software.amazon.awssdk.services.sts.model.Credentials;
import software.amazon.awssdk.services.sts.model.GetCallerIdentityResponse;
import software.amazon.awssdk.services.sts.model.StsException;

import java.time.Instant;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class AwsRoleVerificationServiceImplTest {

    private AwsRoleVerificationServiceImpl service;
    private CloudConnection connection;

    @BeforeEach
    void setUp() {
        service = new AwsRoleVerificationServiceImpl();
        connection = new CloudConnection();
        connection.setId(UUID.randomUUID());
        connection.setRoleArn("arn:aws:iam::123456789012:role/InfraXenReadOnly");
        connection.setExternalId("ext-id-12345");
        connection.setRegion("ap-south-1");
    }

    @Test
    void verifyRoleAndGetAccountId_success_passesExternalIdAndReturnsAccountId() {
        StsClient baseSts = mock(StsClient.class);
        StsClient assumedSts = mock(StsClient.class);
        StsClientBuilder builder = mock(StsClientBuilder.class);

        when(baseSts.assumeRole(any(AssumeRoleRequest.class))).thenReturn(
                AssumeRoleResponse.builder()
                        .credentials(Credentials.builder()
                                .accessKeyId("ASIA_TEMP")
                                .secretAccessKey("SECRET_TEMP")
                                .sessionToken("TOKEN_TEMP")
                                .expiration(Instant.now().plusSeconds(900))
                                .build())
                        .build()
        );
        when(assumedSts.getCallerIdentity()).thenReturn(
                GetCallerIdentityResponse.builder().account("123456789012").build()
        );

        try (MockedStatic<StsClient> stsStatic = mockStatic(StsClient.class)) {
            stsStatic.when(StsClient::builder).thenReturn(builder);
            when(builder.region(any())).thenReturn(builder);
            when(builder.credentialsProvider(any())).thenReturn(builder);
            when(builder.build()).thenReturn(baseSts, assumedSts);

            String accountId = service.verifyRoleAndGetAccountId(connection);

            assertEquals("123456789012", accountId);

            ArgumentCaptor<AssumeRoleRequest> reqCaptor = ArgumentCaptor.forClass(AssumeRoleRequest.class);
            verify(baseSts).assumeRole(reqCaptor.capture());
            assertEquals("arn:aws:iam::123456789012:role/InfraXenReadOnly", reqCaptor.getValue().roleArn());
            assertEquals("ext-id-12345", reqCaptor.getValue().externalId());
        }
    }

    @Test
    void verifyRoleAndGetAccountId_invalidAccountId_throwsIllegalStateException() {
        StsClient baseSts = mock(StsClient.class);
        StsClient assumedSts = mock(StsClient.class);
        StsClientBuilder builder = mock(StsClientBuilder.class);

        when(baseSts.assumeRole(any(AssumeRoleRequest.class))).thenReturn(
                AssumeRoleResponse.builder()
                        .credentials(Credentials.builder()
                                .accessKeyId("ASIA_TEMP")
                                .secretAccessKey("SECRET_TEMP")
                                .sessionToken("TOKEN_TEMP")
                                .expiration(Instant.now().plusSeconds(900))
                                .build())
                        .build()
        );
        when(assumedSts.getCallerIdentity()).thenReturn(
                GetCallerIdentityResponse.builder().account("invalid").build()
        );

        try (MockedStatic<StsClient> stsStatic = mockStatic(StsClient.class)) {
            stsStatic.when(StsClient::builder).thenReturn(builder);
            when(builder.region(any())).thenReturn(builder);
            when(builder.credentialsProvider(any())).thenReturn(builder);
            when(builder.build()).thenReturn(baseSts, assumedSts);

            assertThrows(IllegalStateException.class, () -> service.verifyRoleAndGetAccountId(connection));
        }
    }

    @Test
    void verifyRoleAndGetAccountId_stsAccessDenied_throwsIllegalStateException() {
        StsClient baseSts = mock(StsClient.class);
        StsClientBuilder builder = mock(StsClientBuilder.class);

        when(baseSts.assumeRole(any(AssumeRoleRequest.class)))
                .thenThrow(StsException.builder()
                        .message("Access denied")
                        .awsErrorDetails(AwsErrorDetails.builder().errorCode("AccessDenied").build())
                        .build());

        try (MockedStatic<StsClient> stsStatic = mockStatic(StsClient.class)) {
            stsStatic.when(StsClient::builder).thenReturn(builder);
            when(builder.region(any())).thenReturn(builder);
            when(builder.credentialsProvider(any())).thenReturn(builder);
            when(builder.build()).thenReturn(baseSts);

            IllegalStateException ex = assertThrows(
                    IllegalStateException.class,
                    () -> service.verifyRoleAndGetAccountId(connection)
            );
            assertEquals("AWS role verification failed", ex.getMessage());
        }
    }

    @Test
    void verifyRoleAndGetAccountId_sdkClientError_throwsIllegalStateException() {
        StsClient baseSts = mock(StsClient.class);
        StsClientBuilder builder = mock(StsClientBuilder.class);

        when(baseSts.assumeRole(any(AssumeRoleRequest.class)))
                .thenThrow(SdkClientException.create("Unable to load credentials"));

        try (MockedStatic<StsClient> stsStatic = mockStatic(StsClient.class)) {
            stsStatic.when(StsClient::builder).thenReturn(builder);
            when(builder.region(any())).thenReturn(builder);
            when(builder.credentialsProvider(any())).thenReturn(builder);
            when(builder.build()).thenReturn(baseSts);

            IllegalStateException ex = assertThrows(
                    IllegalStateException.class,
                    () -> service.verifyRoleAndGetAccountId(connection)
            );
            assertEquals("AWS role verification failed", ex.getMessage());
        }
    }
}
