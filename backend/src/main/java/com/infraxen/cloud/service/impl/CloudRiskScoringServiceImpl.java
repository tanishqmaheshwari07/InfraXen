package com.infraxen.cloud.service.impl;

import com.infraxen.cloud.dto.CloudRiskScoreResponse;
import com.infraxen.cloud.entity.CloudConnection;
import com.infraxen.cloud.entity.CloudFinding;
import com.infraxen.cloud.entity.CloudFindingStatus;
import com.infraxen.cloud.repository.CloudConnectionRepository;
import com.infraxen.cloud.repository.CloudFindingRepository;
import com.infraxen.cloud.risk.RiskScoringPolicy;
import com.infraxen.cloud.service.CloudRiskScoringService;
import com.infraxen.organization.service.OrganizationAuthorizationService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class CloudRiskScoringServiceImpl implements CloudRiskScoringService {

    private static final List<CloudFindingStatus> ACTIVE_STATUSES =
            List.of(CloudFindingStatus.OPEN, CloudFindingStatus.ACKNOWLEDGED);

    private final OrganizationAuthorizationService authorizationService;
    private final CloudConnectionRepository cloudConnectionRepository;
    private final CloudFindingRepository cloudFindingRepository;
    private final RiskScoringPolicy riskScoringPolicy;

    @Override
    @Transactional(readOnly = true)
    public CloudRiskScoreResponse getRiskScore(
            UUID userId,
            UUID organizationId,
            UUID cloudConnectionId) {

        authorizationService.requireMembership(userId, organizationId);

        Map<UUID, String> connectionNamesById = new LinkedHashMap<>();
        List<CloudFinding> activeFindings;
        long resolvedCount;

        if (cloudConnectionId != null) {
            CloudConnection connection = cloudConnectionRepository
                    .findByIdAndOrganizationId(cloudConnectionId, organizationId)
                    .orElseThrow(() -> new ResponseStatusException(
                            HttpStatus.NOT_FOUND,
                            "Cloud connection not found"
                    ));
            connectionNamesById.put(
                    connection.getId(),
                    connection.getConnectionName() != null
                            ? connection.getConnectionName()
                            : connection.getId().toString()
            );
            activeFindings = cloudFindingRepository
                    .findAllByOrganizationIdAndCloudConnectionIdAndStatusIn(
                            organizationId,
                            cloudConnectionId,
                            ACTIVE_STATUSES
                    );
            resolvedCount = cloudFindingRepository
                    .countByOrganizationIdAndCloudConnectionIdAndStatus(
                            organizationId,
                            cloudConnectionId,
                            CloudFindingStatus.RESOLVED
                    );
        } else {
            for (CloudConnection conn : cloudConnectionRepository.findAllByOrganizationId(organizationId)) {
                connectionNamesById.put(
                        conn.getId(),
                        conn.getConnectionName() != null
                                ? conn.getConnectionName()
                                : conn.getId().toString()
                );
            }
            activeFindings = cloudFindingRepository
                    .findAllByOrganizationIdAndStatusIn(organizationId, ACTIVE_STATUSES);
            resolvedCount = cloudFindingRepository
                    .countByOrganizationIdAndStatus(organizationId, CloudFindingStatus.RESOLVED);
        }

        return riskScoringPolicy.evaluate(
                organizationId,
                cloudConnectionId,
                activeFindings,
                resolvedCount,
                connectionNamesById,
                OffsetDateTime.now()
        );
    }
}
