package com.infraxen.cloud.service.impl;

import com.infraxen.cloud.dto.CloudConnectionResponse;
import com.infraxen.cloud.dto.CloudConnectionSetupResponse;
import com.infraxen.cloud.dto.CloudConnectionSyncStatusResponse;
import com.infraxen.cloud.dto.CloudSyncHistoryResponse;
import com.infraxen.cloud.dto.CreateCloudConnectionRequest;
import com.infraxen.cloud.dto.PagedResponse;
import com.infraxen.cloud.entity.CloudConnection;
import com.infraxen.cloud.entity.CloudSyncHistory;
import com.infraxen.cloud.repository.CloudConnectionRepository;
import com.infraxen.cloud.repository.CloudSyncHistoryRepository;
import com.infraxen.cloud.security.ExternalIdGenerator;
import com.infraxen.cloud.service.AwsRoleVerificationService;
import com.infraxen.cloud.service.CloudConnectionService;
import com.infraxen.organization.entity.OrganizationRole;
import com.infraxen.organization.service.OrganizationAuthorizationService;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

import lombok.RequiredArgsConstructor;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
@RequiredArgsConstructor
public class CloudConnectionServiceImpl implements CloudConnectionService {

    private static final int MAX_PAGE_SIZE = 100;
    private static final Set<String> ALLOWED_SYNC_SORT_FIELDS = Set.of(
            "startedAt",
            "completedAt",
            "syncStatus",
            "discoveredCount"
    );

    private final CloudConnectionRepository cloudConnectionRepository;
    private final CloudSyncHistoryRepository cloudSyncHistoryRepository;
    private final OrganizationAuthorizationService authorizationService;
    private final ExternalIdGenerator externalIdGenerator;
    private final AwsRoleVerificationService awsRoleVerificationService;

    @Override
    @Transactional
    public CloudConnectionSetupResponse createConnection(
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

        return CloudConnectionSetupResponse.fromEntity(savedConnection);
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

        authorizationService.requireRole(
                userId,
                organizationId,
                OrganizationRole.ADMIN
        );

        CloudConnection connection = cloudConnectionRepository
                .findByIdAndOrganizationId(connectionId, organizationId)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND,
                        "Cloud connection not found"
                ));

        try {
            String accountId =
                    awsRoleVerificationService.verifyRoleAndGetAccountId(connection);

            String[] arnParts = connection.getRoleArn().split(":");

            if (arnParts.length < 6 || !accountId.equals(arnParts[4])) {
                throw new IllegalStateException(
                        "Verified AWS account does not match the configured Role ARN"
                );
            }

            connection.setAccountId(accountId);
            connection.setStatus("ACTIVE");
            connection.setLastVerifiedAt(OffsetDateTime.now());

            CloudConnection savedConnection =
                    cloudConnectionRepository.save(connection);

            return CloudConnectionResponse.fromEntity(savedConnection);

        } catch (Exception exception) {

            connection.setStatus("ERROR");
            cloudConnectionRepository.save(connection);

            throw new ResponseStatusException(
                    HttpStatus.BAD_GATEWAY,
                    "AWS role verification failed. Check the IAM role and trust policy."
            );
        }
    }

    @Override
    @Transactional(readOnly = true)
    public CloudConnectionSyncStatusResponse getSyncStatus(
            UUID userId,
            UUID organizationId,
            UUID connectionId) {

        authorizationService.requireMembership(userId, organizationId);

        CloudConnection connection = cloudConnectionRepository
                .findByIdAndOrganizationId(connectionId, organizationId)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND,
                        "Cloud connection not found"
                ));

        return CloudConnectionSyncStatusResponse.fromEntity(connection);
    }

    @Override
    @Transactional(readOnly = true)
    public PagedResponse<CloudSyncHistoryResponse> getSyncHistory(
            UUID userId,
            UUID organizationId,
            UUID connectionId,
            int page,
            int size,
            String sortBy,
            String direction) {

        authorizationService.requireMembership(userId, organizationId);

        cloudConnectionRepository
                .findByIdAndOrganizationId(connectionId, organizationId)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND,
                        "Cloud connection not found"
                ));

        if (page < 0) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Page index must be zero or greater"
            );
        }
        if (size < 1 || size > MAX_PAGE_SIZE) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Page size must be between 1 and " + MAX_PAGE_SIZE
            );
        }

        String validatedSortBy = validateSyncSortBy(sortBy);
        Sort.Direction sortDirection = validateDirection(direction);
        Pageable pageable = PageRequest.of(page, size, Sort.by(sortDirection, validatedSortBy));

        Page<CloudSyncHistory> historyPage =
                cloudSyncHistoryRepository.findAllByCloudConnectionIdAndOrganizationId(
                        connectionId, organizationId, pageable);

        return PagedResponse.fromPage(historyPage, CloudSyncHistoryResponse::fromEntity);
    }

    @Override
    @Transactional(readOnly = true)
    public CloudSyncHistoryResponse getSyncRunDetails(
            UUID userId,
            UUID organizationId,
            UUID connectionId,
            UUID syncRunId) {

        authorizationService.requireMembership(userId, organizationId);

        cloudConnectionRepository
                .findByIdAndOrganizationId(connectionId, organizationId)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND,
                        "Cloud connection not found"
                ));

        CloudSyncHistory history = cloudSyncHistoryRepository
                .findByIdAndCloudConnectionIdAndOrganizationId(syncRunId, connectionId, organizationId)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND,
                        "Sync run not found"
                ));

        return CloudSyncHistoryResponse.fromEntity(history);
    }

    private String validateSyncSortBy(String sortBy) {
        if (sortBy == null || sortBy.isBlank()) {
            return "startedAt";
        }
        String trimmed = sortBy.trim();
        if (!ALLOWED_SYNC_SORT_FIELDS.contains(trimmed)) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Invalid sortBy field"
            );
        }
        return trimmed;
    }

    private Sort.Direction validateDirection(String direction) {
        if (direction == null || direction.isBlank()) {
            return Sort.Direction.DESC;
        }
        String normalized = direction.trim().toLowerCase(Locale.ROOT);
        if ("asc".equals(normalized)) {
            return Sort.Direction.ASC;
        }
        if ("desc".equals(normalized)) {
            return Sort.Direction.DESC;
        }
        throw new ResponseStatusException(
                HttpStatus.BAD_REQUEST,
                "Invalid sort direction; must be 'asc' or 'desc'"
        );
    }
}
