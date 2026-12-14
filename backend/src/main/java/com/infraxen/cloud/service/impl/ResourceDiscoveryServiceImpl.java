package com.infraxen.cloud.service.impl;

import com.infraxen.cloud.entity.CloudConnection;
import com.infraxen.cloud.entity.CloudResource;
import com.infraxen.cloud.findings.CloudFindingsSyncService;
import com.infraxen.cloud.service.ResourceDiscoveryService;
import com.infraxen.cloud.service.impl.CloudSyncPersistenceService.SyncStartResult;
import com.infraxen.organization.entity.OrganizationRole;
import com.infraxen.organization.service.OrganizationAuthorizationService;

import lombok.RequiredArgsConstructor;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import software.amazon.awssdk.auth.credentials.AwsSessionCredentials;
import software.amazon.awssdk.auth.credentials.DefaultCredentialsProvider;
import software.amazon.awssdk.awscore.exception.AwsServiceException;
import software.amazon.awssdk.core.client.config.ClientOverrideConfiguration;
import software.amazon.awssdk.core.exception.SdkException;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.sts.StsClient;
import software.amazon.awssdk.services.sts.model.AssumeRoleRequest;
import software.amazon.awssdk.services.sts.model.AssumeRoleResponse;
import software.amazon.awssdk.services.sts.model.StsException;

import java.time.Duration;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class ResourceDiscoveryServiceImpl
        implements ResourceDiscoveryService {

    private static final Logger logger =
            LoggerFactory.getLogger(ResourceDiscoveryServiceImpl.class);

    private final CloudSyncPersistenceService cloudSyncPersistenceService;
    private final OrganizationAuthorizationService authorizationService;
    private final AwsEc2DiscoveryAdapter awsEc2DiscoveryAdapter;
    private final AwsS3DiscoveryAdapter awsS3DiscoveryAdapter;
    private final CloudFindingsSyncService cloudFindingsSyncService;

    @Override
    public List<CloudResource> discoverResources(
            UUID userId,
            UUID organizationId,
            UUID cloudConnectionId) {

        return discoverResourcesForJob(null, userId, organizationId, cloudConnectionId);
    }

    @Override
    public List<CloudResource> discoverResourcesForJob(
            UUID jobId,
            UUID userId,
            UUID organizationId,
            UUID cloudConnectionId) {

        boolean isAsyncJob = jobId != null;

        try {
            authorizationService.requireRole(
                    userId,
                    organizationId,
                    OrganizationRole.ADMIN
            );
        } catch (ResponseStatusException exception) {
            if (isAsyncJob && exception.getStatusCode().is4xxClientError()) {
                cloudSyncPersistenceService.markSyncFailed(
                        cloudConnectionId, organizationId, jobId, sanitizeErrorMessage(exception));
            }
            throw exception;
        }

        SyncStartResult syncStart;
        try {
            syncStart = cloudSyncPersistenceService.claimQueuedOrStartSync(
                    jobId,
                    cloudConnectionId,
                    organizationId,
                    userId
            );
        } catch (ResponseStatusException exception) {
            if (isAsyncJob
                    && exception.getStatusCode().is4xxClientError()
                    && exception.getStatusCode().value() != HttpStatus.NOT_FOUND.value()) {
                cloudSyncPersistenceService.markSyncFailed(
                        cloudConnectionId, organizationId, jobId, sanitizeErrorMessage(exception));
            }
            throw exception;
        }

        if (syncStart.alreadyCompleted()) {
            logger.info("Skipping duplicate cloud discovery delivery for already completed job={} organization={} connection={}",
                    jobId, organizationId, cloudConnectionId);
            return Collections.emptyList();
        }

        CloudConnection connection = syncStart.connection();
        UUID syncRunId = syncStart.syncRunId();

        try {
            AwsSessionCredentials credentials = assumeCustomerRole(connection);

            List<CloudResource> discoveredResources = new ArrayList<>();
            discoveredResources.addAll(
                    awsEc2DiscoveryAdapter.discoverInstances(connection, credentials)
            );
            discoveredResources.addAll(
                    awsEc2DiscoveryAdapter.discoverVpcs(connection, credentials)
            );
            discoveredResources.addAll(
                    awsEc2DiscoveryAdapter.discoverVolumes(connection, credentials)
            );
            discoveredResources.addAll(
                    awsEc2DiscoveryAdapter.discoverSubnets(connection, credentials)
            );
            discoveredResources.addAll(
                    awsEc2DiscoveryAdapter.discoverSecurityGroups(connection, credentials)
            );
            discoveredResources.addAll(
                    awsEc2DiscoveryAdapter.discoverNetworkInterfaces(connection, credentials)
            );
            discoveredResources.addAll(
                    awsEc2DiscoveryAdapter.discoverRouteTables(connection, credentials)
            );
            discoveredResources.addAll(
                    awsEc2DiscoveryAdapter.discoverInternetGateways(connection, credentials)
            );
            discoveredResources.addAll(
                    awsEc2DiscoveryAdapter.discoverNatGateways(connection, credentials)
            );
            discoveredResources.addAll(
                    awsS3DiscoveryAdapter.discoverBuckets(connection, credentials)
            );

            List<CloudResource> persistedResources = cloudSyncPersistenceService.saveDiscoveredResourcesAndMarkSuccess(
                    connection.getId(),
                    organizationId,
                    syncRunId,
                    discoveredResources
            );
            reconcileFindingsSafely(organizationId, connection.getId(), syncRunId);
            return persistedResources;

        } catch (ResponseStatusException exception) {
            String safeError = sanitizeErrorMessage(exception);
            if (!isAsyncJob || exception.getStatusCode().is4xxClientError()) {
                cloudSyncPersistenceService.markSyncFailed(
                        cloudConnectionId, organizationId, syncRunId, safeError);
                logger.error("Cloud sync failed for organization={} connection={} syncRunId={} reason={}",
                        organizationId, cloudConnectionId, syncRunId, safeError);
            } else {
                logger.warn("Transient cloud sync error for organization={} connection={} syncRunId={} reason={}",
                        organizationId, cloudConnectionId, syncRunId, safeError);
            }
            throw exception;

        } catch (Exception exception) {
            String safeError = sanitizeErrorMessage(exception);
            HttpStatus status = isPersistenceFailure(exception)
                    ? HttpStatus.INTERNAL_SERVER_ERROR
                    : HttpStatus.BAD_GATEWAY;

            if (exception instanceof AwsServiceException awsEx) {
                String awsCode = awsEx.awsErrorDetails() != null
                        ? awsEx.awsErrorDetails().errorCode()
                        : awsEx.getClass().getSimpleName();
                String awsMessage = awsEx.awsErrorDetails() != null
                        ? awsEx.awsErrorDetails().errorMessage()
                        : awsEx.getMessage();
                logger.error(
                        "AWS service diagnostic organization={} connection={} syncRunId={} statusCode={} errorCode={} requestId={} message={}",
                        organizationId,
                        cloudConnectionId,
                        syncRunId,
                        awsEx.statusCode(),
                        awsCode,
                        awsEx.requestId(),
                        awsMessage
                );
            }

            if (!isAsyncJob) {
                cloudSyncPersistenceService.markSyncFailed(
                        cloudConnectionId, organizationId, syncRunId, safeError);
                logger.error("Cloud sync failed for organization={} connection={} syncRunId={} reason={}",
                        organizationId, cloudConnectionId, syncRunId, safeError);
            } else {
                logger.warn("Transient cloud sync error for organization={} connection={} syncRunId={} reason={}",
                        organizationId, cloudConnectionId, syncRunId, safeError);
            }

            throw new ResponseStatusException(status, safeError);
        }
    }

    private void reconcileFindingsSafely(UUID organizationId, UUID connectionId, UUID syncRunId) {
        if (cloudFindingsSyncService == null || syncRunId == null) {
            return;
        }
        try {
            cloudFindingsSyncService.reconcileAfterSuccessfulSync(organizationId, connectionId, syncRunId);
        } catch (Exception exception) {
            logger.warn("Findings evaluation failed after successful sync organization={} connection={} syncRunId={} error={}",
                    organizationId, connectionId, syncRunId, exception.getClass().getSimpleName());
        }
    }

    protected AwsSessionCredentials assumeCustomerRole(CloudConnection connection) {
        ClientOverrideConfiguration timeoutConfig = ClientOverrideConfiguration.builder()
                .apiCallTimeout(Duration.ofSeconds(30))
                .apiCallAttemptTimeout(Duration.ofSeconds(10))
                .build();

        var stsBuilder = StsClient.builder()
                .region(Region.of(connection.getRegion()))
                .credentialsProvider(DefaultCredentialsProvider.create());
        stsBuilder.overrideConfiguration(timeoutConfig);

        try (StsClient stsClient = stsBuilder.build()) {

            AssumeRoleRequest request = AssumeRoleRequest.builder()
                    .roleArn(connection.getRoleArn())
                    .roleSessionName("InfraXen-Resource-Discovery")
                    .externalId(connection.getExternalId())
                    .durationSeconds(900)
                    .build();

            AssumeRoleResponse response = stsClient.assumeRole(request);
            var credentials = response.credentials();

            return AwsSessionCredentials.create(
                    credentials.accessKeyId(),
                    credentials.secretAccessKey(),
                    credentials.sessionToken()
            );
        } catch (AwsServiceException exception) {
            String awsCode = exception.awsErrorDetails() != null
                    ? exception.awsErrorDetails().errorCode()
                    : exception.getClass().getSimpleName();
            String awsMessage = exception.awsErrorDetails() != null
                    ? exception.awsErrorDetails().errorMessage()
                    : exception.getMessage();
            logger.error(
                    "AWS STS diagnostic stage=STS_ASSUME_ROLE operation=AssumeRole connection={} region={} statusCode={} errorCode={} requestId={} message={}",
                    connection.getId(),
                    connection.getRegion(),
                    exception.statusCode(),
                    awsCode,
                    exception.requestId(),
                    awsMessage
            );
            throw exception;
        }
    }

    private String sanitizeErrorMessage(Exception exception) {
        Throwable effective = exception;
        if (effective instanceof IllegalStateException && effective.getCause() instanceof SdkException cause) {
            effective = cause;
        }
        if (effective instanceof StsException stsEx) {
            String code = stsEx.awsErrorDetails() != null
                    ? stsEx.awsErrorDetails().errorCode()
                    : "StsError";
            return "AWS STS role assumption failed (" + code + ")";
        }
        if (effective instanceof AwsServiceException awsEx) {
            String code = awsEx.awsErrorDetails() != null
                    ? awsEx.awsErrorDetails().errorCode()
                    : "AwsServiceError";
            return "AWS service error during resource discovery (" + code + ")";
        }
        if (effective instanceof SdkException) {
            return "AWS communication error during resource discovery";
        }
        if (isPersistenceFailure(exception)) {
            return "Failed to persist discovered cloud resources";
        }
        if (exception instanceof ResponseStatusException rse && rse.getReason() != null) {
            return rse.getReason();
        }
        return "Cloud resource discovery failed";
    }

    private boolean isPersistenceFailure(Throwable throwable) {
        Throwable current = throwable;
        while (current != null) {
            if (current instanceof DataAccessException) {
                return true;
            }
            current = current.getCause();
        }
        return false;
    }
}
