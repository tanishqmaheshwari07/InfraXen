package com.infraxen.cloud.service.impl;

import com.infraxen.cloud.dto.CloudConnectionResponse;
import com.infraxen.cloud.dto.CreateCloudConnectionRequest;
import com.infraxen.cloud.entity.CloudConnection;
import com.infraxen.cloud.repository.CloudConnectionRepository;
import com.infraxen.cloud.security.ExternalIdGenerator;
import com.infraxen.cloud.service.CloudConnectionService;
import com.infraxen.organization.entity.OrganizationRole;
import com.infraxen.organization.service.OrganizationAuthorizationService;
import java.util.List;
import lombok.RequiredArgsConstructor;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.UUID;

@Service
@RequiredArgsConstructor
public class CloudConnectionServiceImpl implements CloudConnectionService {

    private final CloudConnectionRepository cloudConnectionRepository;
    private final OrganizationAuthorizationService authorizationService;
    private final ExternalIdGenerator externalIdGenerator;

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
}
