
package com.infraxen.cloud.service.impl;

import com.infraxen.cloud.entity.CloudConnection;
import com.infraxen.cloud.entity.CloudResource;
import com.infraxen.cloud.repository.CloudConnectionRepository;
import com.infraxen.cloud.repository.CloudResourceRepository;
import com.infraxen.cloud.service.ResourceDiscoveryService;
import com.infraxen.organization.entity.OrganizationRole;
import com.infraxen.organization.service.OrganizationAuthorizationService;

import lombok.RequiredArgsConstructor;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import software.amazon.awssdk.auth.credentials.AwsSessionCredentials;
import software.amazon.awssdk.auth.credentials.DefaultCredentialsProvider;
import software.amazon.awssdk.services.sts.StsClient;
import software.amazon.awssdk.services.sts.model.AssumeRoleRequest;
import software.amazon.awssdk.services.sts.model.AssumeRoleResponse;

import java.util.List;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class ResourceDiscoveryServiceImpl
        implements ResourceDiscoveryService {

    private final CloudConnectionRepository cloudConnectionRepository;
    private final CloudResourceRepository cloudResourceRepository;
    private final OrganizationAuthorizationService authorizationService;
    private final AwsEc2DiscoveryAdapter awsEc2DiscoveryAdapter;
    private final AwsS3DiscoveryAdapter awsS3DiscoveryAdapter;

    @Override
    @Transactional
    public List<CloudResource> discoverResources(
            UUID userId,
            UUID organizationId,
            UUID cloudConnectionId) {

        authorizationService.requireRole(
                userId,
                organizationId,
                OrganizationRole.ADMIN
        );

        CloudConnection connection = cloudConnectionRepository
                .findByIdAndOrganizationId(
                        cloudConnectionId,
                        organizationId
                )
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND,
                        "Cloud connection not found"
                ));

        if (!"ACTIVE".equals(connection.getStatus())) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Cloud connection must be verified before discovery"
            );
        }

        AwsSessionCredentials credentials =
                assumeCustomerRole(connection);

        List<CloudResource> discoveredResources = new java.util.ArrayList<>();

            discoveredResources.addAll(
                    awsEc2DiscoveryAdapter.discoverInstances(
                            connection,
                            credentials
                    )
            );

            discoveredResources.addAll(
                    awsEc2DiscoveryAdapter.discoverVpcs(
                            connection,
                            credentials
                    )
            );

            discoveredResources.addAll(
                    awsEc2DiscoveryAdapter.discoverVolumes(
                            connection,
                            credentials
                    )
            );

            discoveredResources.addAll(
                    awsS3DiscoveryAdapter.discoverBuckets(
                            connection,
                            credentials
                    )
            );

        for (CloudResource resource : discoveredResources) {

            cloudResourceRepository
                    .findByCloudConnectionIdAndResourceTypeAndExternalResourceId(
                            connection.getId(),
                            resource.getResourceType(),
                            resource.getExternalResourceId()
                    )
                    .ifPresent(existing -> resource.setId(existing.getId()));

            cloudResourceRepository.save(resource);
        }
        return discoveredResources;
    }

    private AwsSessionCredentials assumeCustomerRole(
            CloudConnection connection) {

        try (StsClient stsClient = StsClient.builder()
                .region(software.amazon.awssdk.regions.Region.of(
                        connection.getRegion()))
                .credentialsProvider(DefaultCredentialsProvider.create())
                .build()) {

            AssumeRoleRequest request = AssumeRoleRequest.builder()
                    .roleArn(connection.getRoleArn())
                    .roleSessionName("InfraXen-Resource-Discovery")
                    .externalId(connection.getExternalId())
                    .durationSeconds(900)
                    .build();

            AssumeRoleResponse response =
                    stsClient.assumeRole(request);

            var credentials = response.credentials();

            return AwsSessionCredentials.create(
                    credentials.accessKeyId(),
                    credentials.secretAccessKey(),
                    credentials.sessionToken()
            );
        }
    }
}
