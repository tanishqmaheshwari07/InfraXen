package com.infraxen.cloud.service.impl;

import com.infraxen.cloud.entity.CloudConnection;
import com.infraxen.cloud.entity.CloudResource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import software.amazon.awssdk.auth.credentials.AwsSessionCredentials;
import software.amazon.awssdk.core.exception.SdkClientException;
import software.amazon.awssdk.core.pagination.sync.SdkIterable;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.S3ClientBuilder;
import software.amazon.awssdk.services.s3.model.Bucket;
import software.amazon.awssdk.services.s3.model.GetBucketLocationRequest;
import software.amazon.awssdk.services.s3.model.GetBucketLocationResponse;
import software.amazon.awssdk.services.s3.model.S3Exception;
import software.amazon.awssdk.services.s3.paginators.ListBucketsIterable;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class AwsS3DiscoveryAdapterTest {

    private AwsS3DiscoveryAdapter adapter;
    private CloudConnection connection;
    private AwsSessionCredentials credentials;

    @BeforeEach
    void setUp() {
        adapter = new AwsS3DiscoveryAdapter();
        connection = new CloudConnection();
        connection.setId(UUID.randomUUID());
        connection.setRegion("ap-south-1");

        credentials = AwsSessionCredentials.create("ASIA_TEST", "SECRET_TEST", "SESSION_TEST");
    }

    @Test
    void discoverBuckets_handlesSpecialRegionsAndLocationFailure() {
        Bucket usEastBucket = Bucket.builder().name("us-east-bucket").creationDate(Instant.now()).build();
        Bucket euBucket = Bucket.builder().name("eu-bucket").creationDate(Instant.now()).build();
        Bucket apBucket = Bucket.builder().name("ap-bucket").creationDate(null).build();
        Bucket deniedBucket = Bucket.builder().name("denied-bucket").creationDate(Instant.now()).build();

        S3Client s3Client = mock(S3Client.class);
        ListBucketsIterable paginator = mock(ListBucketsIterable.class);
        SdkIterable<Bucket> bucketsIterable = () -> List.of(
                usEastBucket, euBucket, apBucket, deniedBucket).iterator();

        when(s3Client.listBucketsPaginator()).thenReturn(paginator);
        when(paginator.buckets()).thenReturn(bucketsIterable);

        when(s3Client.getBucketLocation(argThat((GetBucketLocationRequest req) ->
                req != null && "us-east-bucket".equals(req.bucket()))))
                .thenReturn(GetBucketLocationResponse.builder().locationConstraint((String) null).build());
        when(s3Client.getBucketLocation(argThat((GetBucketLocationRequest req) ->
                req != null && "eu-bucket".equals(req.bucket()))))
                .thenReturn(GetBucketLocationResponse.builder().locationConstraint("EU").build());
        when(s3Client.getBucketLocation(argThat((GetBucketLocationRequest req) ->
                req != null && "ap-bucket".equals(req.bucket()))))
                .thenReturn(GetBucketLocationResponse.builder().locationConstraint("ap-south-1").build());
        when(s3Client.getBucketLocation(argThat((GetBucketLocationRequest req) ->
                req != null && "denied-bucket".equals(req.bucket()))))
                .thenThrow(S3Exception.builder().message("Access Denied").statusCode(403).build());

        try (MockedStatic<S3Client> s3Static = mockS3Builder(s3Client)) {
            List<CloudResource> results = adapter.discoverBuckets(connection, credentials);

            assertEquals(4, results.size());

            assertEquals("us-east-1", results.get(0).getRegion());
            assertEquals("S3_BUCKET", results.get(0).getResourceType());
            assertEquals("ACTIVE", results.get(0).getStatus());

            assertEquals("eu-west-1", results.get(1).getRegion());

            assertEquals("ap-south-1", results.get(2).getRegion());
            assertNull(results.get(2).getDetails().get("creationDate"));

            assertEquals("unknown", results.get(3).getRegion());
            assertEquals(false, results.get(3).getDetails().get("locationResolved"));
        }
    }

    @Test
    void discoverBuckets_listBucketsFailure_throwsIllegalStateException() {
        S3Client s3Client = mock(S3Client.class);
        when(s3Client.listBucketsPaginator())
                .thenThrow(SdkClientException.create("Network error"));

        try (MockedStatic<S3Client> s3Static = mockS3Builder(s3Client)) {
            assertThrows(
                    IllegalStateException.class,
                    () -> adapter.discoverBuckets(connection, credentials)
            );
        }
    }

    private MockedStatic<S3Client> mockS3Builder(S3Client s3Client) {
        S3ClientBuilder builder = mock(S3ClientBuilder.class);
        MockedStatic<S3Client> s3Static = mockStatic(S3Client.class);
        s3Static.when(S3Client::builder).thenReturn(builder);
        when(builder.region(any())).thenReturn(builder);
        when(builder.credentialsProvider(any())).thenReturn(builder);
        when(builder.build()).thenReturn(s3Client);
        return s3Static;
    }
}
