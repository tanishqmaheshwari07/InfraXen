package com.infraxen.cloud.service.impl;

import com.infraxen.cloud.entity.CloudConnection;
import com.infraxen.cloud.entity.CloudResource;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import software.amazon.awssdk.auth.credentials.AwsSessionCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.awscore.exception.AwsServiceException;
import software.amazon.awssdk.core.client.config.ClientOverrideConfiguration;
import software.amazon.awssdk.core.exception.SdkException;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.Bucket;
import software.amazon.awssdk.services.s3.model.GetBucketLocationRequest;
import software.amazon.awssdk.services.s3.model.GetBucketLocationResponse;

import java.time.Duration;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Component
public class AwsS3DiscoveryAdapter {

    private static final Logger logger =
            LoggerFactory.getLogger(AwsS3DiscoveryAdapter.class);

    public List<CloudResource> discoverBuckets(
            CloudConnection connection,
            AwsSessionCredentials credentials) {

        List<CloudResource> resources = new ArrayList<>();

        ClientOverrideConfiguration timeoutConfig = ClientOverrideConfiguration.builder()
                .apiCallTimeout(Duration.ofSeconds(30))
                .apiCallAttemptTimeout(Duration.ofSeconds(10))
                .build();

        var s3Builder = S3Client.builder()
                .region(Region.of(connection.getRegion()))
                .credentialsProvider(
                        StaticCredentialsProvider.create(credentials)
                );
        s3Builder.overrideConfiguration(timeoutConfig);

        try (S3Client s3Client = s3Builder.build()) {

            for (Bucket bucket : s3Client.listBucketsPaginator().buckets()) {

                String bucketName = bucket.name();
                if (bucketName == null || bucketName.isBlank()) {
                    continue;
                }

                String bucketRegion = resolveBucketRegion(s3Client, connection, bucketName);
                boolean locationResolved = !"unknown".equals(bucketRegion);

                CloudResource resource = new CloudResource();
                resource.setCloudConnectionId(connection.getId());
                resource.setProvider("AWS");
                resource.setResourceType("S3_BUCKET");
                resource.setExternalResourceId(bucketName);
                resource.setResourceName(bucketName);
                resource.setRegion(bucketRegion);
                resource.setStatus("ACTIVE");

                Map<String, Object> details = new LinkedHashMap<>();
                details.put(
                        "creationDate",
                        bucket.creationDate() != null ? bucket.creationDate().toString() : null
                );
                details.put("bucketRegion", bucketRegion);
                details.put("locationResolved", locationResolved);
                resource.setDetails(details);

                resources.add(resource);
            }

        } catch (SdkException exception) {
            String errorCode = extractErrorCode(exception);
            logger.error(
                    "AWS S3 bucket discovery failed for cloud connection {}. Error code: {}",
                    connection.getId(),
                    errorCode
            );
            throw new IllegalStateException("AWS S3 discovery failed", exception);
        }

        return resources;
    }

    private String resolveBucketRegion(
            S3Client s3Client,
            CloudConnection connection,
            String bucketName) {

        try {
            GetBucketLocationResponse locationResponse = s3Client.getBucketLocation(
                    GetBucketLocationRequest.builder()
                            .bucket(bucketName)
                            .build()
            );

            String location = locationResponse.locationConstraintAsString();
            if (location == null || location.isBlank()) {
                return Region.US_EAST_1.id();
            }
            if ("EU".equalsIgnoreCase(location)) {
                return Region.EU_WEST_1.id();
            }
            return location;

        } catch (SdkException exception) {
            String errorCode = extractErrorCode(exception);
            logger.warn(
                    "Unable to resolve S3 bucket location for connection {} and bucket {}. Error code: {}",
                    connection.getId(),
                    bucketName,
                    errorCode
            );
            return "unknown";
        }
    }

    private String extractErrorCode(SdkException exception) {
        if (exception instanceof AwsServiceException awsException
                && awsException.awsErrorDetails() != null) {
            return awsException.awsErrorDetails().errorCode();
        }
        return exception.getClass().getSimpleName();
    }
}
