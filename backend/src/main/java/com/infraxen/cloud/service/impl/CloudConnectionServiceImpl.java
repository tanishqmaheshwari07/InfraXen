
package com.infraxen.cloud.service.impl;

import com.infraxen.cloud.dto.CloudConnectionResponse;
import com.infraxen.cloud.dto.CreateCloudConnectionRequest;
import com.infraxen.cloud.entity.CloudConnection;
import com.infraxen.cloud.repository.CloudConnectionRepository;
import com.infraxen.cloud.security.ExternalIdGenerator;
import com.infraxen.cloud.service.AwsRoleVerificationService;
import com.infraxen.cloud.service.CloudConnectionService;
import com.infraxen.organization.entity.OrganizationRole;
import com.infraxen.organization.service.OrganizationAuthorizationService;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

import lombok.RequiredArgsConstructor;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
@RequiredArgsConstructor
public class CloudConnectionServiceImpl implements CloudConnectionService {

    private final CloudConnectionRepository cloudConnectionRepository;
    private final OrganizationAuthorizationService authorizationService;
    private final ExternalIdGenerator externalIdGenerator;
    private final AwsRoleVerificationService awsRoleVerificationService;

    @Override
    @Transactional
    public CloudConnectionResponse createConnection(
            UUID userId,
            UUID organizationId,
            CreateCloudConnectionRequest request) {

        authorizationService.requireRole(
                userId,
                organizationId,
                OrganizationRole.ADMIN
        );

        if (cloudConnectionRepository.existsByOrganizationIdAndRoleArn(
                organizationId,
                request.roleArn())) {

            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "This AWS role is already connected to the organization"
            );
        }

        CloudConnection connection = new CloudConnection();

        connection.setOrganizationId(organizationId);
        connection.setCreatedByUserId(userId);
        connection.setConnectionName(request.connectionName());
        connection.setRoleArn(request.roleArn());
        connection.setRegion(request.region());
        connection.setExternalId(externalIdGenerator.generate());

        CloudConnection savedConnection =
                cloudConnectionRepository.save(connection);

        return CloudConnectionResponse.fromEntity(savedConnection);
    }

    @Override
    @Transactional(readOnly = true)
    public List<CloudConnectionResponse> getConnections(
            UUID userId,
            UUID organizationId) {

        authorizationService.requireRole(
                userId,
                organizationId,
                OrganizationRole.ADMIN
        );

        return cloudConnectionRepository
                .findAllByOrganizationId(organizationId)
                .stream()
                .map(CloudConnectionResponse::fromEntity)
                .toList();
    }

    @Override
    public CloudConnectionResponse verifyConnection(
            UUID userId,
            UUID organizationId,
            UUID connectionId) {

        // Step 1: Authorize organization ADMIN or OWNER
        authorizationService.requireRole(
                userId,
                organizationId,
                OrganizationRole.ADMIN
        );

        // Step 2: Find connection within this organization
        CloudConnection connection = cloudConnectionRepository
                .findByIdAndOrganizationId(connectionId, organizationId)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND,
                        "Cloud connection not found"
                ));

        try {
            // Step 3: Verify AWS access using STS
            String accountId =
                    awsRoleVerificationService.verifyRoleAndGetAccountId(connection);

            // Step 4: Extract expected account ID from Role ARN
            String[] arnParts = connection.getRoleArn().split(":");

            if (arnParts.length < 6 || !accountId.equals(arnParts[4])) {
                throw new IllegalStateException(
                        "Verified AWS account does not match the configured Role ARN"
                );
            }

            // Step 5: Update connection after successful verification
            connection.setAccountId(accountId);
            connection.setStatus("ACTIVE");
            connection.setLastVerifiedAt(OffsetDateTime.now());

            CloudConnection savedConnection =
                    cloudConnectionRepository.save(connection);

            return CloudConnectionResponse.fromEntity(savedConnection);

        } catch (Exception exception) {

            // Step 6: Save failed verification status
            connection.setStatus("ERROR");
            cloudConnectionRepository.save(connection);

            throw new ResponseStatusException(
                    HttpStatus.BAD_GATEWAY,
                    "AWS role verification failed. Check the IAM role and trust policy."
            );
        }
    }
}
